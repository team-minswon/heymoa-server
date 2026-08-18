package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeMessageCodec
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionClient
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    private val elevenLabsClient: ElevenLabsRealtimeTranscriptionClient,
    private val properties: TranscriptionProperties,
    private val metrics: TranscriptionMetrics,
    private val eventPublisher: ApplicationEventPublisher,
    private val audioIngestHandler: AudioIngestHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val contexts = ConcurrentHashMap<String, RuntimeContext>()

    fun connect(userId: String, sessionId: String, emit: (TranscriptionStreamEvent) -> Unit) {
        val context = RuntimeContext(sessionId, userId, emit)
        if (contexts.putIfAbsent(sessionId, context) != null) {
            log.warn(
                "전사 stream 중복 연결 거절: userId={}, sessionId={}, reason=DUPLICATE_CONNECTION",
                userId,
                sessionId,
            )
            throw DuplicateTranscriptionConnectionException()
        }
        try {
            context.noteId = lifecycleHandler.requireConnectable(userId, sessionId)
        } catch (exception: Exception) {
            contexts.remove(sessionId, context)
            throw exception
        }

        val providerStartedAt = System.nanoTime()
        val connection = try {
            elevenLabsClient.connect { event -> handleProviderEvent(context, INITIAL_PROVIDER_STREAM_SEQ, event) }
        } catch (exception: Exception) {
            metrics.providerConnectFailed()
            fail(
                context,
                TranscriptionSessionEndReason.STT_PROVIDER_ERROR,
                TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED,
                "실시간 전사 서버에 연결하지 못했습니다.",
                exception = exception,
            )
            return
        }
        val connectionAccepted = context.lock.withLock {
            if (context.terminal || contexts[sessionId] !== context) {
                false
            } else {
                context.connection = connection
                true
            }
        }
        if (!connectionAccepted) {
            runCatching { connection.close() }
            return
        }
        metrics.providerConnectSucceeded()
        val providerReadyDuration = Duration.ofNanos(System.nanoTime() - providerStartedAt)
        metrics.providerReady(providerReadyDuration)

        try {
            lifecycleHandler.activate(userId, sessionId)
            context.activatedAtNanos = System.nanoTime()
            openAudioBuffer(context)
            emit(context, TranscriptionStreamEvent.Connected(sessionId))
            if (context.terminal) return
            log.info(
                "전사 stream 연결 완료: userId={}, sessionId={}, providerReadyMs={}",
                userId,
                sessionId,
                providerReadyDuration.toMillis(),
            )
        } catch (exception: Exception) {
            context.lock.withLock {
                contexts.remove(sessionId, context)
                context.terminal = true
                context.closing = true
            }
            runCatching { connection.close() }
            throw exception
        }
    }

    fun receiveAudio(sessionId: String, chunkSeq: Int, captureSamples: Long, audio: ByteArray) {
        val context = requireContext(sessionId, "RECEIVE_AUDIO")
        val maxAudioFrameBytes = minOf(
            properties.websocket.maxBinaryMessageSize.toBytes(),
            MAX_PROVIDER_AUDIO_CHUNK_BYTES,
        )
        // frame 제약 검사는 순수 계산이라 lock 밖에서 먼저 합니다. 재연결 중이라고 건너뛰면
        // 계약이 INVALID_AUDIO_FRAME으로 끊기로 한 frame이 조용히 통과합니다.
        val validFrame = audio.isNotEmpty() &&
            audio.size % PCM_SAMPLE_BYTES == 0 &&
            audio.size <= maxAudioFrameBytes
        // 재연결은 lock을 최대 connectTimeout만큼 잡습니다. 그동안 도착한 frame을 lock에 줄 세우면
        // non-fair lock이 풀리는 순서를 보장하지 않아 provider에 뒤섞인 오디오가 들어갑니다.
        // 그래서 버리되, 전사 타임라인이 앞당겨지지 않도록 byte 수는 세어 둡니다.
        if (validFrame && context.reconnecting) {
            context.droppedAudioBytes.addAndGet(audio.size.toLong())
            return
        }
        var flush: PendingUpload? = null
        context.lock.withLock {
            if (context.closing || context.terminal) return
            if (!validFrame) {
                failLocked(
                    context,
                    TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR,
                    TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                    "PCM 오디오 frame은 비어 있지 않은 짝수 byte이며 허용된 최대 크기 이하여야 합니다.",
                    detail = "audioBytes=${audio.size}, maxAudioFrameBytes=$maxAudioFrameBytes",
                )
                return
            }
            val connection = context.connection
            if (connection == null) {
                context.droppedAudioBytes.addAndGet(audio.size.toLong())
                return
            }
            try {
                connection.sendAudio(audio)
            } catch (exception: Exception) {
                // 죽은 소켓에 쓰면 여기로 옵니다. Closed callback보다 이 경로가 먼저 도달할 수 있어
                // 둘 다 재연결로 보내야 합니다 — 한쪽만 고치면 frame 타이밍에 따라 절반만 고쳐집니다.
                // provider에 닿지 못한 이 frame도 타임라인에는 있어야 하므로 버린 byte로 셉니다.
                context.droppedAudioBytes.addAndGet(audio.size.toLong())
                reconnectOrFailLocked(context, exception, "audioSendFailed")
                return
            }
            context.totalAudioBytes += audio.size
            context.uncommittedAudioBytes += audio.size
            metrics.audioReceived(audio.size)
            flush = bufferLocked(context, chunkSeq, captureSamples, audio)
        }
        // **락 밖에서 올린다.** S3 왕복이 100ms 대인데 그동안 락을 쥐고 있으면 그 세션의
        // 오디오가 통째로 밀린다 — 업체로 가는 경로까지 같이 막힌다.
        flush?.let { upload(context, it) }
    }

    /** 좌표 없는 조각. 계약이 INVALID_AUDIO_FRAME 으로 끊기로 한 자리다. */
    fun invalidAudioFrame(sessionId: String, detail: String) {
        val context = contexts[sessionId] ?: return
        fail(
            context,
            TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR,
            TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
            "PCM 오디오 frame 은 chunkSeq 와 captureSamples 를 함께 실어야 합니다.",
            detail = detail,
        )
    }

    /**
     * 버퍼에 넣고, 낼 것이 생겼으면 순번을 붙여 돌려준다. **락 안에서만** 부른다 —
     * 순번이 여기서 결정되므로 두 조각이 같은 번호를 받으면 S3 키가 겹친다.
     */
    private fun bufferLocked(
        context: RuntimeContext,
        chunkSeq: Int,
        captureSamples: Long,
        audio: ByteArray,
    ): PendingUpload? {
        val buffer = context.audioBuffer ?: return null
        val result = buffer.append(chunkSeq, captureSamples, audio, clock.instant())
        if (result.droppedChunks > 0) {
            metrics.audioChunksDropped(result.droppedChunks)
            log.warn(
                "오디오 버퍼 상한 초과로 조각을 버립니다: sessionId={}, droppedChunks={}",
                context.sessionId,
                result.droppedChunks,
            )
        }
        val ready = result.ready ?: return null
        return PendingUpload(context.nextObjectSeq++, ready)
    }

    /**
     * 올리고 **성공했을 때만** ACK 한다. 「보냈다」와 「내구 저장했다」는 다르다 — 못 올린
     * 구간을 ACK 하면 브라우저가 그 조각을 버리고, 그러면 유일한 사본이 사라진다.
     */
    private fun upload(context: RuntimeContext, pending: PendingUpload) {
        val stored = audioIngestHandler.ingest(
            noteId = context.noteId,
            sessionId = context.sessionId,
            objectSeq = pending.objectSeq,
            pending = pending.audioObject,
        ) ?: return
        context.lock.withLock {
            context.audioSamples += MeetingAxis.samplesOf(stored.bytes)
            // **캡처 축의 원점이 0 이 아니다.** AudioWorklet 의 currentFrame 은 AudioContext 가
            // 만들어진 뒤로 계속 오르는 값이라, 세션의 첫 조각이 이미 큰 수를 싣고 온다.
            // 첫 오브젝트의 위치를 원점으로 잡지 않으면 이 세션의 길이가 그만큼 부풀려진다.
            if (context.captureOriginSamples < 0) context.captureOriginSamples = stored.captureStartSamples
            val spanFromOrigin = stored.captureEndSamples - context.captureOriginSamples
            context.captureSpanSamples = maxOf(context.captureSpanSamples, spanFromOrigin)
            if (stored.lastChunkSeq <= context.ackedThroughChunkSeq) return@withLock
            context.ackedThroughChunkSeq = stored.lastChunkSeq
            emit(context, TranscriptionStreamEvent.Ack(stored.lastChunkSeq))
        }
    }

    /** 남은 버퍼를 낸다. 종료·중단·프로세스 종료가 부른다. */
    private fun drainAudio(context: RuntimeContext) {
        val pending = context.lock.withLock {
            val buffer = context.audioBuffer ?: return
            buffer.drain()?.let { PendingUpload(context.nextObjectSeq++, it) }
        } ?: return
        upload(context, pending)
    }

    /**
     * 상태가 **바뀔 때만** 보낸다. 재연결이 여러 번 돌아도 `DEGRADED` 는 한 번이다 —
     * 같은 말을 반복하면 화면이 깜빡인다.
     */
    private fun emitCaptureStateLocked(context: RuntimeContext, state: TranscriptionStreamEvent.CaptureState.State) {
        if (context.captureState == state) return
        context.captureState = state
        emit(context, TranscriptionStreamEvent.CaptureState(state))
    }

    private fun openAudioBuffer(context: RuntimeContext) {
        if (!audioIngestHandler.enabled) return
        // 순번을 저장된 값에서 이어 붙인다. 프로세스가 죽었다 살아난 뒤 0 부터 다시 매기면
        // 조건부 PUT 이 옛 오브젝트에 막혀 그 세션의 적재가 통째로 멈춘다.
        context.nextObjectSeq = audioIngestHandler.nextObjectSeq(context.sessionId)
        context.audioBuffer = audioIngestHandler.newBuffer()
    }

    private fun sealAudio(context: RuntimeContext, finalChunkSeq: Int?) {
        if (context.audioBuffer == null) return
        val (audioSamples, captureSpanSamples) = context.lock.withLock {
            context.audioSamples to maxOf(context.captureSpanSamples, context.audioSamples)
        }
        runCatching { lifecycleHandler.sealAudio(context.sessionId, audioSamples, captureSpanSamples, finalChunkSeq) }
            .onFailure { log.error("세션 오디오 길이 저장 실패: sessionId={}", context.sessionId, it) }
    }

    /**
     * **배포로 죽을 때 버퍼를 민다** (APP-416).
     *
     * 프로세스가 죽는 원인의 대부분은 배포다. `stop_grace_period: 30s` 와 Spring 의 graceful
     * shutdown(20초)이 이미 있으므로 그 안에서 밀면 배포로 인한 소리 유실이 0 이 된다.
     * 남는 것은 SIGKILL · OOM · 인스턴스 정지뿐이고 그것은 드물다.
     *
     * 유예 안에 못 끝내면 잘린다. 세션당 1 MB 미만이라 정상 상황에서는 안 넘지만,
     * **넘으면 미련 없이 나간다** — 종료를 막는 것이 더 나쁘다.
     */
    @PreDestroy
    fun flushOnShutdown() {
        val open = contexts.values.filter { it.audioBuffer != null }
        if (open.isEmpty()) return
        log.info("종료 전 오디오 버퍼를 밉니다: sessionCount={}", open.size)
        open.forEach { context ->
            runCatching { drainAudio(context) }
                .onFailure { log.error("종료 전 오디오 버퍼 flush 실패: sessionId={}", context.sessionId, it) }
        }
    }

    /** 올릴 준비가 된 오브젝트와 그 순번. 순번은 락 안에서 매겨진다. */
    private data class PendingUpload(val objectSeq: Int, val audioObject: SessionAudioBuffer.PendingObject)

    /**
     * **STOMP 계약에서 사라졌다** — 브라우저가 커밋 시점을 정하지 않는다 (APP-416).
     *
     * 메서드는 남긴다. 지금 확정 경계를 만드는 것은 업체의 VAD 하나뿐인데, 업체를 Soniox 로
     * 갈면서 경계가 `<end>` 로 바뀐다([APP-417](https://linear.app/minswon/issue/APP-417)) —
     * 그때 이 자리가 서버가 스스로 경계를 찍는 입구가 된다. 지우고 다시 만들 것을 지금 지우면
     * 폐기된 commit 을 되돌리는 경로([rollbackDiscardedCommit])의 검증도 같이 사라진다.
     *
     * **프로덕션 호출자가 없다.** APP-417 이 붙이거나, 안 붙이면 그때 지운다.
     */
    fun commit(sessionId: String) {
        val context = requireContext(sessionId, "COMMIT")
        context.lock.withLock {
            if (!context.closing && !context.terminal) commitLocked(context, awaitDrain = false)
        }
    }

    /**
     * 종료는 이것 하나다. `commit` 은 계약에서 사라졌다 — 브라우저가 커밋 시점을 정하지 않는다.
     *
     * [finalChunkSeq] 는 브라우저가 **보냈다고 말하는** 마지막 번호다. 서버가 받은 것과
     * 대조해 봉인을 가른다. 하나도 못 보냈으면 `-1` 이다.
     */
    fun stop(sessionId: String, finalChunkSeq: Int) {
        val context = requireContext(sessionId, "STOP")
        // 남은 소리를 먼저 낸다. 세션이 닫힌 뒤에 올리면 그 오브젝트가 어느 세션 것인지
        // 아무도 모르는 상태로 잠깐 존재한다.
        drainAudio(context)
        var remainingNanos = properties.elevenlabs.finalDrainTimeout.toNanos()
        context.lock.withLock {
            if (context.terminal) return
            context.closing = true
            log.debug(
                "전사 stream 종료 요청: sessionId={}, totalAudioBytes={}, uncommittedAudioBytes={}, " +
                    "pendingCommits={}, awaitingStopCommit={}, hasActivePartial={}",
                sessionId,
                context.totalAudioBytes,
                context.uncommittedAudioBytes,
                context.pendingCommits.size,
                context.awaitingStopCommit,
                context.hasActivePartial,
            )
            commitLocked(context, awaitDrain = true)
            while (!context.isDrained() && remainingNanos > 0 && !context.terminal) {
                remainingNanos = context.drained.awaitNanos(remainingNanos)
            }
            if (context.terminal) {
                return
            }
            if (!context.isDrained()) {
                metrics.stopDrainTimeout()
                failLocked(
                    context,
                    TranscriptionSessionEndReason.STT_PROVIDER_ERROR,
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "전사 완료 응답을 기다리는 중 시간이 초과되었습니다.",
                    detail = "finalDrainTimeoutMs=${properties.elevenlabs.finalDrainTimeout.toMillis()}",
                )
                return
            }
            context.terminal = true
            contexts.remove(sessionId, context)
        }

        runCatching { context.connection?.close() }
        sealAudio(context, finalChunkSeq)
        try {
            lifecycleHandler.complete(sessionId)
            metrics.sessionCompleted(context.elapsed())
            log.info(
                "전사 stream 완료: userId={}, sessionId={}, durationMs={}, audioBytes={}, segmentCount={}",
                context.userId,
                sessionId,
                context.elapsed().toMillis(),
                context.totalAudioBytes,
                context.persistedSegmentCount,
            )
            emitDirect(context, TranscriptionStreamEvent.Completed(sessionId))
        } catch (exception: Exception) {
            log.error("전사 stream 완료 상태 저장 실패: sessionId={}", sessionId, exception)
            runCatching { lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) }
                .onFailure { interruptFailure ->
                    log.error("전사 stream 중단 상태 저장 실패: sessionId={}", sessionId, interruptFailure)
                }
            metrics.sessionInterrupted(TranscriptionSessionEndReason.INTERNAL_ERROR, context.elapsed())
            emitDirect(
                context,
                TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                    "전사 세션을 완료하지 못했습니다.",
                ),
            )
        }
    }

    fun disconnect(sessionId: String) {
        val context = contexts[sessionId] ?: return
        // 끊긴 것을 알자마자 남은 소리를 낸다. 여기서 안 내면 그 30초는 아무도 안 낸다.
        drainAudio(context)
        context.lock.withLock {
            if (context.terminal) return
            context.terminal = true
            context.closing = true
            // **remove를 락 안에서 합니다.** 밖에서 먼저 지우면 락을 얻기까지 "map에는 없는데
            // terminal도 아닌" 창이 생기고, 그 사이 도착한 provider 이벤트는
            // handleProviderEvent의 stale context 검사 하나에만 걸립니다 — 그것이 없으면
            // 끊긴 client에 유령 Partial이 나가고 노트 토픽으로 팬아웃됩니다.
            // 다른 제거 지점 넷(connect 실패·stop·failLocked)은 모두 락 안에서 terminal과 함께
            // 하는데 여기만 아니었습니다. 맞춥니다 — 그래야 "map에 없으면 terminal"이 불변식이
            // 되고, 저 검사는 진짜 이중 방어가 됩니다.
            contexts.remove(sessionId, context)
        }
        runCatching { context.connection?.close() }
        // 브라우저가 마지막 번호를 못 알려 준 종료다. finalChunkSeq 를 비워 두면 봉인이
        // TRUNCATED 로 갈린다 — 실제로 잘린 것이 맞다.
        sealAudio(context, finalChunkSeq = null)
        try {
            lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        } catch (exception: Exception) {
            // **재던지지 않습니다.** 유일한 호출자가 SessionDisconnectEvent 리스너인데, 기본
            // SimpleApplicationEventMulticaster는 리스너 예외를 잡지 않고 남은 리스너 호출을
            // 중단합니다 — 여기서 던지면 NoteTopicSubscriptionInterceptor.disconnect가 실행되지
            // 않아 구독 맵에 유령이 남고, 그 노트가 maxSubscribersPerNote에 걸려 신규 구독을
            // 조용히 거부합니다. 회수 경로는 프로세스 재시작뿐입니다.
            log.error("전사 stream 연결 종료 상태 저장 실패: sessionId={}", sessionId, exception)
            return
        }
        metrics.sessionInterrupted(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, context.elapsed())
        log.info(
            "전사 stream 연결 종료: userId={}, sessionId={}, reason={}, durationMs={}, audioBytes={}, segmentCount={}",
            context.userId,
            sessionId,
            TranscriptionSessionEndReason.CLIENT_DISCONNECTED,
            context.elapsed().toMillis(),
            context.totalAudioBytes,
            context.persistedSegmentCount,
        )
    }

    fun clientProtocolError(sessionId: String) {
        val context = contexts[sessionId] ?: return
        fail(
            context,
            TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR,
            TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
            "지원하지 않는 STOMP message입니다.",
            detail = "unsupported STOMP message",
        )
    }

    private fun commitLocked(context: RuntimeContext, awaitDrain: Boolean): Boolean {
        if (
            context.uncommittedAudioBytes == 0L ||
            context.terminal
        ) {
            return false
        }
        val pending = createPendingFinal(context)
        context.pendingCommits.addLast(pending)
        if (awaitDrain) context.awaitingStopCommit = true
        return try {
            requireNotNull(context.connection).commit()
            context.uncommittedAudioBytes = 0
            metrics.commit()
            true
        } catch (exception: Exception) {
            context.pendingCommits.remove(pending)
            rollbackDiscardedCommit(context, pending)
            if (awaitDrain) context.awaitingStopCommit = false
            reconnectOrFailLocked(context, exception, "commitFailed")
            false
        }
    }

    private fun handleProviderEvent(
        context: RuntimeContext,
        streamSeq: Int,
        event: ElevenLabsRealtimeTranscriptionEvent,
    ) {
        if (contexts[context.sessionId] !== context) return
        context.lock.withLock {
            if (context.terminal) return
            // 교체된 소켓이 뒤늦게 보내는 이벤트는 버립니다. 안 그러면 죽은 커넥션의 Closed가
            // 방금 살려낸 세션을 다시 죽입니다.
            if (streamSeq != context.providerStreamSeq) return
            when (event) {
                is ElevenLabsRealtimeTranscriptionEvent.SessionStarted -> Unit

                is ElevenLabsRealtimeTranscriptionEvent.Partial -> emitPartial(context, event.text)

                is ElevenLabsRealtimeTranscriptionEvent.Committed -> completeUtterance(context, event.text)

                is ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps -> log.debug(
                    "요청하지 않은 ElevenLabs timestamp final 무시: sessionId={}",
                    context.sessionId,
                )

                is ElevenLabsRealtimeTranscriptionEvent.Error -> {
                    if (handleEmptyStopCommit(context, event)) return
                    if (context.ignoreProviderTermination) return
                    val detail = "providerCode=${event.code}, providerMessage=${event.message}"
                    // transport가 죽은 것만 재연결합니다. provider가 보낸 protocol error
                    // (auth_error·quota_exceeded 등)는 다시 열어도 같은 답이 오므로 치명 처리합니다.
                    if (event.code == ElevenLabsRealtimeTranscriptionClient.CONNECTION_ERROR_CODE) {
                        reconnectOrFailLocked(context, detail = detail)
                    } else {
                        failProviderLocked(context, detail = detail)
                    }
                }

                is ElevenLabsRealtimeTranscriptionEvent.Closed -> {
                    if (context.ignoreProviderTermination) return
                    reconnectOrFailLocked(
                        context,
                        detail = "providerStatusCode=${event.statusCode}, providerReason=${event.reason}",
                    )
                }
            }
        }
    }

    private fun emitPartial(context: RuntimeContext, text: String) {
        if (text.isBlank()) return
        context.hasActivePartial = true
        if (!context.firstPartialRecorded && text.isNotBlank()) {
            context.firstPartialRecorded = true
            metrics.firstPartial(context.elapsed())
        }
        publishTopicEvent(
            NoteTranscriptPartialEvent(
                noteId = context.noteId,
                transcriptionSessionId = context.sessionId,
                utteranceId = context.activeUtteranceId,
                text = text,
            ),
        )
        emit(context, TranscriptionStreamEvent.Partial(context.activeUtteranceId, text))
    }

    /**
     * 응답을 받지 못한 채 폐기하는 commit이 이미 가져간 sequence와 utteranceId를 되돌립니다.
     *
     * sequence는 계약(asyncapi.yml)이 "세션 안에서 1부터 빈틈없이 증가"로 정의하므로 저장되지
     * 못한 commit이 번호만 소비하고 사라지면 안 됩니다. utteranceId는 클라이언트가 그 id의
     * final을 받아야 화면에 띄운 partial을 지우기 때문에, 폐기와 함께 잃어버리면 그 partial이
     * 세션이 끝날 때까지 남습니다.
     */
    private fun rollbackDiscardedCommit(context: RuntimeContext, discarded: PendingFinal) {
        context.nextSequence = minOf(context.nextSequence, discarded.boundary.sequence)
        context.activeUtteranceId = discarded.utteranceId
    }

    /**
     * 재연결 창에서 버린 frame의 byte를 누적 오디오에 넘깁니다.
     *
     * `reconnecting`을 읽고 나서 실제로 더하기까지가 원자적이지 않아, 재연결이 끝나는 순간에
     * 걸친 frame은 재연결 시점의 인계에서 빠질 수 있습니다. 그래서 확정 경계를 계산할 때
     * 한 번 더 받아 갑니다 — 늦어도 다음 segment 경계 전에는 합산되므로 타임라인이 밀리지 않습니다.
     *
     * ponytail: 그 한 frame(보통 100ms 이하)은 재연결 직후 segment의 startedAtMs 안쪽으로
     * 들어가, 공백이 실제보다 조금 늦게 시작한 것처럼 기록됩니다. 이음매에서 이미 미확정
     * 구간 전체(관측 1.4~16.1초)가 전사에서 빠지므로 그보다 두 자릿수 작은 오차이고,
     * 없애려면 재연결을 lock 밖으로 빼는 재구조화가 필요합니다. 이음매 유실 자체를 없애는
     * 선제 로테이션(APP-265 제외 범위)을 할 때 같이 정리하는 것이 맞습니다.
     */
    private fun drainDroppedAudioBytes(context: RuntimeContext) {
        context.totalAudioBytes += context.droppedAudioBytes.getAndSet(0)
    }

    private fun createPendingFinal(context: RuntimeContext): PendingFinal {
        drainDroppedAudioBytes(context)
        val endedAtMs = context.totalAudioBytes / PCM_BYTES_PER_MILLISECOND
        val pending = PendingFinal(
            utteranceId = context.activeUtteranceId,
            boundary = CommitBoundary(
                sequence = context.nextSequence++,
                startedAtMs = context.lastCommitEndedAtMs,
                endedAtMs = endedAtMs,
            ),
        )
        context.lastCommitEndedAtMs = endedAtMs
        context.activeUtteranceId = TSID.Factory.getTsid().toString()
        return pending
    }

    private fun completeUtterance(context: RuntimeContext, transcript: String) {
        val text = transcript.trim()
        // 확정 전사가 왔다는 건 현재 커넥션이 살아 있다는 뜻입니다. 상한은 "연속 실패"에만 걸어야
        // 긴 회의에서 오래전 재연결 이력 때문에 복구를 포기하는 일이 없습니다.
        context.reconnectAttempts = 0
        val requestedCommit = context.pendingCommits.removeFirstOrNull()
        val pending = requestedCommit ?: createPendingFinal(context)
        if (requestedCommit == null) context.uncommittedAudioBytes = 0
        context.hasActivePartial = false
        if (context.pendingCommits.isEmpty()) context.awaitingStopCommit = false
        if (context.closing) {
            log.debug(
                "전사 stream 종료 중 committed 처리: sessionId={}, pendingCommits={}, awaitingStopCommit={}",
                context.sessionId,
                context.pendingCommits.size,
                context.awaitingStopCommit,
            )
        }
        if (text.isEmpty()) {
            metrics.transcriptEmpty()
            signalIfDrained(context)
            return
        }
        val result = try {
            persistTranscriptSegmentHandler(
                PersistTranscriptSegmentCommand(
                    sessionId = context.sessionId,
                    sequence = pending.boundary.sequence,
                    text = text,
                    startedAtMs = pending.boundary.startedAtMs,
                    endedAtMs = pending.boundary.endedAtMs,
                ),
            )
        } catch (exception: Exception) {
            metrics.transcriptFailed()
            failLocked(
                context,
                TranscriptionSessionEndReason.INTERNAL_ERROR,
                TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                "확정 전사를 저장하지 못했습니다.",
                exception = exception,
            )
            return
        }
        context.persistedSegmentCount++
        metrics.completedLatency(context.elapsed())
        publishTopicEvent(
            NoteTranscriptFinalEvent(
                noteId = context.noteId,
                transcriptionSessionId = result.transcriptionSessionId,
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
            ),
        )
        emit(
            context,
            TranscriptionStreamEvent.Final(
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
                // 실시간에는 항상 비어 있다. 화자는 PRO-32 가 회의 뒤에 채운다.
                speakerLabel = null,
            ),
        )
        signalIfDrained(context)
    }

    private fun handleEmptyStopCommit(
        context: RuntimeContext,
        event: ElevenLabsRealtimeTranscriptionEvent.Error,
    ): Boolean {
        if (
            event.code != "insufficient_audio_activity" ||
            !context.closing ||
            !context.awaitingStopCommit
        ) {
            return false
        }
        log.debug(
            "전사 stream 종료 commit에 확정할 audio 없음: sessionId={}",
            context.sessionId,
        )
        context.pendingCommits.clear()
        context.uncommittedAudioBytes = 0
        context.hasActivePartial = false
        context.awaitingStopCommit = false
        context.ignoreProviderTermination = true
        signalIfDrained(context)
        return true
    }

    private fun signalIfDrained(context: RuntimeContext) {
        if (context.isDrained()) context.drained.signalAll()
    }

    private fun emit(context: RuntimeContext, event: TranscriptionStreamEvent) {
        if (context.terminal) return
        try {
            context.emit(event)
        } catch (exception: Exception) {
            failLocked(
                context,
                TranscriptionSessionEndReason.INTERNAL_ERROR,
                TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                "WebSocket event를 전송하지 못했습니다.",
                exception = exception,
            )
        }
    }

    private fun emitDirect(context: RuntimeContext, event: TranscriptionStreamEvent) {
        runCatching { context.emit(event) }
            .onFailure { exception ->
                log.error(
                    "전사 WebSocket terminal event 전송 실패: sessionId={}, eventType={}",
                    context.sessionId,
                    event.javaClass.simpleName,
                    exception,
                )
            }
    }

    private fun publishTopicEvent(event: NoteTopicEvent) {
        runCatching { eventPublisher.publishEvent(event) }
            .onFailure {
                log.error(
                    "노트 실시간 이벤트 발행 실패: noteId={}, eventType={}",
                    event.noteId,
                    event::class.simpleName,
                    it,
                )
            }
    }

    /**
     * provider 소켓이 죽었을 때 도메인 세션을 끝내지 않고 커넥션만 새로 엽니다.
     *
     * 종료 코드나 경과 시간이 아니라 "소켓이 죽었다"를 트리거로 쓰기 때문에 세션 시간 상한,
     * provider의 임의 세션 회수, 네트워크 순단이 모두 같은 경로로 처리됩니다.
     * 재연결에 실패하거나 상한을 넘기면 그때 기존처럼 세션을 중단합니다.
     */
    private fun reconnectOrFailLocked(context: RuntimeContext, exception: Exception? = null, detail: String? = null) {
        if (context.terminal) return
        // 최초 connection이 등록되기 전, 즉 connect()가 아직 진행 중일 때는 재연결하지 않습니다.
        // 여기서 교체해도 바깥 connect()가 반환값으로 덮어써서 새 소켓이 유실되고
        // 이후 audio가 이미 닫힌 소켓으로 나갑니다.
        if (
            context.connection == null ||
            context.closing ||
            context.reconnectAttempts >= MAX_RECONNECT_ATTEMPTS
        ) {
            failProviderLocked(context, exception, detail)
            return
        }
        context.reconnectAttempts++
        context.reconnecting = true
        // **소리는 계속 쌓이는데 글자만 멈춘다.** 안 알리면 사용자는 녹음이 고장난 줄 알고
        // 멀쩡한 회의를 중단한다 — 서버만 아는 사실이라 서버가 말해야 한다.
        emitCaptureStateLocked(context, TranscriptionStreamEvent.CaptureState.State.DEGRADED)
        runCatching { context.connection?.close() }
        context.connection = null
        val streamSeq = context.providerStreamSeq + 1
        log.warn(
            "전사 provider 재연결 시도: userId={}, sessionId={}, attempt={}, detail={}, durationMs={}",
            context.userId,
            context.sessionId,
            context.reconnectAttempts,
            detail,
            context.elapsed().toMillis(),
        )
        val connection = try {
            elevenLabsClient.connect { event -> handleProviderEvent(context, streamSeq, event) }
        } catch (reconnectFailure: Exception) {
            context.reconnecting = false
            metrics.providerReconnectFailed()
            failProviderLocked(context, reconnectFailure, detail)
            return
        }
        context.providerStreamSeq = streamSeq
        context.connection = connection
        // 옛 세션은 이 commit들에 영영 응답하지 못합니다. 안 비우면 이후 stop()이
        // final drain timeout까지 기다렸다가 실패합니다.
        context.pendingCommits.firstOrNull()?.let { rollbackDiscardedCommit(context, it) }
        context.pendingCommits.clear()
        context.awaitingStopCommit = false
        // 발화 상태만 내리고 activeUtteranceId는 그대로 둡니다. 클라이언트는 utteranceId별로
        // partial을 들고 있다가 같은 id의 final에서 지우므로(heymoa-web transcript-reducer),
        // 여기서 id를 새로 발급하면 끊기기 직전의 partial이 지워질 기회를 잃고 화면에 남습니다.
        // 같은 id를 유지하면 다음 partial이 덮어쓰고 다음 final이 정리합니다.
        context.hasActivePartial = false
        // 확정되지 못한 채 옛 소켓과 함께 사라진 구간 + 재연결 창에서 버린 frame입니다.
        // 둘 다 전사에는 없지만 타임라인에는 있어야 뒤 segment의 시각이 앞당겨지지 않습니다.
        drainDroppedAudioBytes(context)
        context.uncommittedAudioBytes = 0
        context.lastCommitEndedAtMs = context.totalAudioBytes / PCM_BYTES_PER_MILLISECOND
        context.reconnecting = false
        emitCaptureStateLocked(context, TranscriptionStreamEvent.CaptureState.State.LIVE)
        metrics.providerReconnectSucceeded()
        log.info(
            "전사 provider 재연결 완료: userId={}, sessionId={}, attempt={}, audioBytes={}",
            context.userId,
            context.sessionId,
            context.reconnectAttempts,
            context.totalAudioBytes,
        )
    }

    private fun failProviderLocked(context: RuntimeContext, exception: Exception? = null, detail: String? = null) {
        failLocked(
            context,
            TranscriptionSessionEndReason.STT_PROVIDER_ERROR,
            TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
            "실시간 전사 처리에 실패했습니다.",
            exception = exception,
            detail = detail,
        )
    }

    private fun fail(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        message: String,
        exception: Exception? = null,
        detail: String? = null,
    ) {
        context.lock.withLock { failLocked(context, reason, code, message, exception, detail) }
    }

    private fun failLocked(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        message: String,
        exception: Exception? = null,
        detail: String? = null,
    ) {
        if (context.terminal) return
        context.terminal = true
        context.closing = true
        contexts.remove(context.sessionId, context)
        runCatching { context.connection?.close() }
        logFailure(context, reason, code, detail, exception)
        runCatching { lifecycleHandler.interrupt(context.sessionId, reason) }
            .onFailure { interruptFailure ->
                log.error(
                    "전사 stream 중단 상태 저장 실패: sessionId={}, reason={}",
                    context.sessionId,
                    reason,
                    interruptFailure,
                )
            }
        metrics.sessionInterrupted(reason, context.elapsed())
        emitDirect(context, TranscriptionStreamEvent.Error(code, message))
        context.drained.signalAll()
    }

    private fun requireContext(sessionId: String, operation: String): RuntimeContext = contexts[sessionId] ?: run {
        log.warn(
            "비활성 전사 stream message 거절: sessionId={}, operation={}, reason=SESSION_NOT_ACTIVE",
            sessionId,
            operation,
        )
        throw TranscriptionSessionNotActiveException()
    }

    private fun logFailure(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        detail: String?,
        exception: Exception?,
    ) {
        val message =
            "전사 stream 중단: userId={}, sessionId={}, reason={}, errorCode={}, detail={}, durationMs={}, " +
                "audioBytes={}, uncommittedAudioBytes={}, pendingCommits={}, segmentCount={}"
        val arguments = arrayOf<Any?>(
            context.userId,
            context.sessionId,
            reason,
            code,
            detail,
            context.elapsed().toMillis(),
            context.totalAudioBytes,
            context.uncommittedAudioBytes,
            context.pendingCommits.size,
            context.persistedSegmentCount,
        )
        if (reason == TranscriptionSessionEndReason.INTERNAL_ERROR && exception != null) {
            log.error(message, *arguments, exception)
        } else if (reason == TranscriptionSessionEndReason.INTERNAL_ERROR) {
            log.error(message, *arguments)
        } else if (exception != null) {
            log.warn(message, *arguments, exception)
        } else {
            log.warn(message, *arguments)
        }
    }

    private data class CommitBoundary(val sequence: Long, val startedAtMs: Long, val endedAtMs: Long)

    private data class PendingFinal(val utteranceId: String, val boundary: CommitBoundary)

    private class RuntimeContext(
        val sessionId: String,
        val userId: String,
        val emit: (TranscriptionStreamEvent) -> Unit,
    ) {
        val lock = ReentrantLock()
        val drained = lock.newCondition()
        val pendingCommits = ArrayDeque<PendingFinal>()
        val createdAtNanos = System.nanoTime()

        /** 재연결 창에서 버린 frame의 byte 수입니다. lock 밖에서 더해지므로 atomic을 씁니다. */
        val droppedAudioBytes = AtomicLong()

        /** lock 밖에서 읽습니다 — 재연결이 lock을 오래 잡는 동안 audio가 줄 서지 않게 하려는 것입니다. */
        @Volatile
        var reconnecting = false

        var activeUtteranceId: String = TSID.Factory.getTsid().toString()
        lateinit var noteId: String
        var connection: ElevenLabsRealtimeTranscriptionConnection? = null

        // 이 세션이 지금까지 연 provider 스트림이 몇 번째인가. 재연결마다 오른다.
        // 메모리에만 있고 DB 와 무관하다 — 세션을 다른 프로세스가 이어받는 일은 없다.
        var providerStreamSeq = INITIAL_PROVIDER_STREAM_SEQ

        /** 적재가 꺼져 있으면 `null` 이다. 안 쓸 바이트를 힙에 들고 있을 이유가 없다. */
        var audioBuffer: SessionAudioBuffer? = null
        var nextObjectSeq = 0

        /** 소리가 **있는** 샘플. 내구 저장된 것만 센다. */
        var audioSamples = 0L

        /** 그 사이의 공백까지 포함한 회의 축 길이. 차이가 이 세션이 잃은 소리다. */
        var captureSpanSamples = 0L

        /** 이 세션의 첫 조각이 실은 캡처 위치. `-1` 이면 아직 아무것도 안 남았다. */
        var captureOriginSamples = -1L

        /** 마지막으로 보낸 상태. 회복하면 사라지고 **조회 응답에 안 남는다**. */
        var captureState = TranscriptionStreamEvent.CaptureState.State.LIVE
        var ackedThroughChunkSeq = -1
        var reconnectAttempts = 0
        var activatedAtNanos = createdAtNanos
        var totalAudioBytes = 0L
        var uncommittedAudioBytes = 0L
        var persistedSegmentCount = 0L
        var lastCommitEndedAtMs = 0L
        var nextSequence = 1L
        var awaitingStopCommit = false
        var closing = false
        var terminal = false
        var firstPartialRecorded = false
        var hasActivePartial = false
        var ignoreProviderTermination = false

        fun isDrained(): Boolean = !awaitingStopCommit && pendingCommits.isEmpty()

        fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - activatedAtNanos)
    }

    companion object {
        private const val INITIAL_PROVIDER_STREAM_SEQ = 0

        /**
         * 연속 실패 상한입니다. 확정 전사가 하나라도 오면 0으로 되돌아갑니다.
         * provider가 열자마자 닫는 상황(quota 소진 등)에서 유료 API를 무한히 두드리지 않게 합니다.
         */
        private const val MAX_RECONNECT_ATTEMPTS = 3

        private const val PCM_SAMPLE_BYTES = 2
        private const val PCM_BYTES_PER_MILLISECOND =
            ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * PCM_SAMPLE_BYTES / 1_000L
        private const val MAX_PROVIDER_AUDIO_CHUNK_BYTES =
            ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * PCM_SAMPLE_BYTES.toLong()
    }
}
