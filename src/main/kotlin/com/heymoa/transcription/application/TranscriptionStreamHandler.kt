package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.UtteranceAccumulator
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    private val sonioxClient: SonioxRealtimeTranscriptionClient,
    private val objectMapper: tools.jackson.databind.ObjectMapper,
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
            openProviderStream(context, INITIAL_PROVIDER_STREAM_SEQ)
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
            val activated = lifecycleHandler.activate(userId, sessionId)
            // 스트림 원점이 이 값 위에 섭니다. 세션이 열릴 때 확정되고 이후 안 바뀝니다.
            context.noteOffsetMs = activated.noteOffsetMs
            context.streamOriginMs = activated.noteOffsetMs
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
        // 그냥 버립니다. 예전에는 버린 byte 를 세어 타임라인을 밀었는데, 좌표가 토큰에서
        // 오는 지금은 셀 이유가 없습니다 — 그 구간은 업체가 못 들었으므로 글이 비는 것이 맞습니다.
        if (validFrame && context.reconnecting) return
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
            val connection = context.connection ?: return
            // 종료 요청은 다른 인스턴스에서 처리될 수 있다. touchChunk의 15초 UPDATE 간격을
            // 이 확인에 재사용하면 그동안 종료 후 오디오가 Soniox와 S3로 흘러간다.
            // DB를 못 읽은 프레임도 보내지 않는다. 다음 프레임에서 다시 확인한다.
            val active = try {
                lifecycleHandler.isActive(sessionId)
            } catch (exception: Exception) {
                log.warn("오디오 전송 전 세션 상태 확인 실패: sessionId={}", sessionId, exception)
                metrics.audioChunksDropped(1)
                return
            }
            if (!active) {
                foldRemotelyClosed(context)
                return
            }
            try {
                connection.sendAudio(audio)
            } catch (exception: Exception) {
                // 죽은 소켓에 쓰면 여기로 옵니다. Closed callback보다 이 경로가 먼저 도달할 수 있어
                // 둘 다 재연결로 보내야 합니다 — 한쪽만 고치면 frame 타이밍에 따라 절반만 고쳐집니다.
                reconnectOrFailLocked(context, exception, "audioSendFailed")
                return
            }
            context.totalAudioBytes += audio.size
            context.lastAudioAtNanos = System.nanoTime()
            metrics.audioReceived(audio.size)
            // 스트림 원점이 이 값에서 나옵니다. 조각마다 올라가야 재연결 지점이 정확합니다.
            if (context.captureOriginSamples < 0) {
                context.captureOriginSamples = captureSamples
                context.firstAudioAtNanos = System.nanoTime()
            }
            context.lastCaptureSamples = captureSamples + MeetingAxis.samplesOf(audio.size.toLong())
            // 봉인이 이 값을 브라우저가 말한 마지막 번호와 대조한다
            context.highestChunkSeq = maxOf(context.highestChunkSeq, chunkSeq)
            touchChunk(context)
            // **접혔으면 이 프레임은 버리고 나간다.** `touchChunk` 가 닫힌 세션을 발견하면
            // 그 자리에서 버퍼를 비우고 오디오를 봉인하는데, 그러고 나서 이 프레임을 넣으면
            // 임계치 미만이면 지워진 context 안에 영영 남고, 넘으면 **봉인 뒤에 S3 로 올라가**
            // `audioSamples`·`captureSpanSamples` 와 어긋난다. 회의가 끝난 뒤의 소리다.
            if (context.terminal) return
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
        ) ?: run {
            context.lock.withLock { context.audioObjectsFailed++ }
            return
        }
        context.lock.withLock {
            context.audioObjectsStored++
            context.audioSamples += MeetingAxis.samplesOf(stored.bytes)
            // **캡처 축의 원점이 0 이 아니다.** AudioWorklet 의 currentFrame 은 AudioContext 가
            // 만들어진 뒤로 계속 오르는 값이라, 세션의 첫 조각이 이미 큰 수를 싣고 온다.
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
     * **소리가 안 가는 동안 업체 연결을 붙잡는다 (APP-479).**
     *
     * 업체는 오디오도 keepalive 도 20초 넘게 안 오면 연결을 닫는다. 브라우저 망이 끊기면
     * 우리 쪽 연결은 멀쩡한데 보낼 소리만 없어지므로, 안 보내면 **20초 만에 세션이 죽는다.**
     * 실제로 그렇게 회의 하나가 끊겼다.
     *
     * **[TranscriptionProperties.KeepaliveProperties.maxIdle] 을 넘으면 그만 보낸다** —
     * 업체가 스트림 전체 길이로 과금하므로 끊긴 회의를 영영 붙잡으면 돈만 나간다.
     *
     * 그 값은 `transcription.watchdog.stale-after` 와 **같이 움직여야 한다.** 워치독은 DB 만
     * 만지고 이 안의 스트림은 안 닫으므로, maxIdle 이 더 길면 이미 닫힌 세션을 붙잡는다.
     */
    fun sendKeepalives() {
        val now = System.nanoTime()
        val idleAfter = properties.soniox.keepalive.idleAfter.toNanos()
        val maxIdle = properties.soniox.keepalive.maxIdle.toNanos()
        contexts.values.forEach { context ->
            // 재연결은 lock 을 connectTimeout 만큼 잡는다. 그 lock 에 줄 서면 다른 세션의 keepalive 까지 멈춘다
            if (context.reconnecting) return@forEach
            val connection = context.lock.withLock {
                if (context.terminal || context.closing) return@withLock null
                val idle = now - context.lastAudioAtNanos
                if (idle < idleAfter || idle > maxIdle) return@withLock null
                context.connection
            } ?: return@forEach
            // 소켓이 죽어 있으면 예외가 난다. 삼킨다 — keepalive 실패로 회의를 끝낼 이유가
            // 없고, 진짜로 끊겼다면 provider 이벤트나 워치독이 알아서 잡는다
            runCatching { connection.keepalive() }
                .onFailure { log.debug("keepalive 전송 실패: sessionId={}", context.sessionId, it) }
        }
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

    /**
     * 워치독이 읽을 시각을 남깁니다. **눌러서 씁니다** — 조각이 초당 10개라 그대로 쓰면
     * 세션 하나가 초당 10번의 UPDATE 를 냅니다.
     *
     * [TOUCH_INTERVAL_NANOS] 를 늘리려면 `transcription.watchdog.stale-after` 를 같이 봐야
     * 합니다. 이 간격이 그 임계의 하한을 정합니다 — 살아 있는 세션도 이만큼은 뒤처집니다.
     */
    private fun touchChunk(context: RuntimeContext) {
        val now = System.nanoTime()
        if (now - context.lastTouchedAtNanos < TOUCH_INTERVAL_NANOS) return
        context.lastTouchedAtNanos = now
        val stillActive = runCatching { lifecycleHandler.touchChunk(context.sessionId) }
            // 갱신에 실패한 것은 「닫혔다」가 아니라 「못 물어봤다」다. DB 가 한 번 흔들렸다고
            // 진행 중인 녹음을 끊으면 안 된다.
            .onFailure { log.warn("세션 마지막 조각 시각 갱신 실패: sessionId={}", context.sessionId, it) }
            .getOrDefault(true)
        if (!stillActive) foldRemotelyClosed(context)
    }

    /**
     * DB 의 세션이 다른 경로에서 이미 닫혔다. 이 스트림을 접는다.
     *
     * **회의 종료가 ACTIVE 세션을 닫게 되면서 처음 가능해진 상태다.** 전에는 종료가 409 로
     * 거절했기 때문에 「web 이 먼저 스트림을 끊는다」가 전제였고, 오디오 경로가 그 전제 위에
     * 서 있었다. 전제를 버렸으니 받는 쪽이 스스로 접어야 한다 — 안 그러면 닫힌 세션의 소리가
     * 계속 업체와 S3 로 나가고 발화 저장이 던지기 시작한다.
     *
     * [RuntimeContext] 가 인스턴스 인메모리라 종료 요청이 **다른 박스**에 닿을 수 있다.
     * 그래서 종료가 이 스트림을 직접 못 끊고, 이렇게 스트림이 스스로 알아채는 길이 필요하다.
     *
     * 상태는 이미 닫혔으므로 [TranscriptionSessionLifecycleHandler.interrupt] 를 부르지 않는다 —
     * 부르면 「진행 가능한 세션만 중단할 수 있습니다」로 던진다. 봉인은 한 번 더 찍어도
     * 안전하고(끝난 세션이면 조용히 넘어간다), 브라우저에게는 오류가 아니라 정상 종료로 말한다.
     */
    private fun foldRemotelyClosed(context: RuntimeContext) {
        drainAudio(context)
        context.lock.withLock {
            if (context.terminal) return
            context.accumulator.drain(context.streamOriginMs)?.let { persistUtterance(context, it) }
            context.terminal = true
            context.closing = true
            contexts.remove(context.sessionId, context)
        }
        runCatching { context.connection?.close() }
        sealAudio(context, finalChunkSeq = null)
        metrics.sessionInterrupted(TranscriptionSessionEndReason.MEETING_ENDED, context.elapsed())
        // 위의 마지막 발화 저장이 실패했으면 그쪽이 이미 오류로 끝냈다. 정상 종료를 덧붙이면
        // 브라우저가 종단 이벤트 둘을 받는다.
        if (context.failing) return
        log.info(
            "닫힌 세션이라 전사 stream 을 접습니다: userId={}, sessionId={}, durationMs={}, audioBytes={}",
            context.userId,
            context.sessionId,
            context.elapsed().toMillis(),
            context.totalAudioBytes,
        )
        emitDirect(context, TranscriptionStreamEvent.Completed(context.sessionId))
    }

    private fun openAudioBuffer(context: RuntimeContext) {
        if (!audioIngestHandler.enabled) return
        // 순번을 저장된 값에서 이어 붙인다. 프로세스가 죽었다 살아난 뒤 0 부터 다시 매기면
        // 조건부 PUT 이 옛 오브젝트에 막혀 그 세션의 적재가 통째로 멈춘다.
        context.nextObjectSeq = audioIngestHandler.nextObjectSeq(context.sessionId)
        context.audioBuffer = audioIngestHandler.newBuffer()
    }

    /**
     * **적재가 꺼져 있어도 부른다.** 예전에는 버퍼가 없으면 건너뛰었는데, 그러면
     * `finalChunkSeq` 가 저장되지 않아 **봉인 판정이 아예 불가능해진다** — 소리를 안 남기는
     * 것과 「어디까지 받았나」를 모르는 것은 다른 문제다. 적재가 꺼져 있으면 길이만 0 이다.
     */
    private fun sealAudio(context: RuntimeContext, finalChunkSeq: Int?) {
        var headMs = 0L
        var tailMs = 0L
        val (audioSamples, captureSpanSamples, seal) = context.lock.withLock {
            // 조각마다 락 안에서 쓰는 값이라 읽는 것도 락 안에서 한다
            headMs = context.headMs()
            tailMs = context.tailMs()
            Triple(
                context.audioSamples,
                maxOf(context.captureSpanSamples, context.audioSamples),
                sealOf(context, finalChunkSeq),
            )
        }
        runCatching {
            lifecycleHandler.sealAudio(context.sessionId, audioSamples, captureSpanSamples, finalChunkSeq, seal)
        }.onFailure { log.error("세션 오디오 길이 저장 실패: sessionId={}", context.sessionId, it) }
        // 「이 회의 소리가 어떻게 끝났나」에 답하는 유일한 줄이다. 봉인은 행으로만 남고 판정
        // 과정이 안 남으면, 나중에 TRUNCATED 를 보고도 브라우저가 멈춘 것인지 우리가 놓친
        // 것인지 되짚을 수가 없다. `objectsFailed` 가 그 둘을 가른다.
        log.info(
            "세션 오디오 봉인: sessionId={}, seal={}, audioSamples={}, captureSpanSamples={}, " +
                "elapsedMs={}, headMs={}, tailMs={}, " +
                "finalChunkSeq={}, highestChunkSeq={}, objectsStored={}, objectsFailed={}",
            context.sessionId,
            seal,
            audioSamples,
            captureSpanSamples,
            context.elapsed().toMillis(),
            headMs,
            tailMs,
            finalChunkSeq,
            context.highestChunkSeq,
            context.audioObjectsStored,
            context.audioObjectsFailed,
        )
    }

    /**
     * **끝의 유실은 공백으로 안 드러난다.** 공백은 「다음 조각의 시작 − 이전 조각의 끝」이라
     * 뒤가 있어야 계산되는데, 녹음이 그냥 끊겨서 끝나면 다음이 없다. 마지막 3분이 아예 안
     * 왔는데 회의록은 완전한 것처럼 보인다.
     *
     * `finalChunkSeq` 가 그 구멍을 막는다 — 브라우저가 「내가 421번까지 보냈다」고 말하고
     * 서버가 받은 것과 대조한다.
     *
     * **봉인은 「끝까지 받았나」이지 「완벽한가」가 아니다.** 중간 구멍은 `gaps[]` 가 말한다.
     */
    private fun sealOf(context: RuntimeContext, finalChunkSeq: Int?): RecordingSeal = when {
        // stop 을 못 받았다. 워치독·연결 끊김·서버 재시작이 여기다
        finalChunkSeq == null -> RecordingSeal.TRUNCATED

        // 조각을 하나도 안 보냈다고 말했다. 받은 것도 없으면 그것대로 완결이다
        finalChunkSeq < 0 -> RecordingSeal.COMPLETE

        context.highestChunkSeq >= finalChunkSeq -> RecordingSeal.COMPLETE

        else -> RecordingSeal.TRUNCATED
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
        var remainingNanos = properties.soniox.finalDrainTimeout.toNanos()
        context.lock.withLock {
            if (context.terminal) return
            context.closing = true
            log.debug(
                "전사 stream 종료 요청: sessionId={}, totalAudioBytes={}, hasActivePartial={}",
                sessionId,
                context.totalAudioBytes,
                context.hasActivePartial,
            )
            // **스트림을 끝낸다.** 이 신호를 받아야 업체가 남은 응답과 finished 를 보낸다.
            // 보내다 실패하면 기다릴 상대가 없으므로 곧바로 drain 으로 친다.
            runCatching { context.connection?.finish() }
                .onFailure { context.providerFinished = true }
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
                    detail = "finalDrainTimeoutMs=${properties.soniox.finalDrainTimeout.toMillis()}",
                )
                return
            }
            // <end> 없이 끝난 마지막 발화를 마저 저장합니다. 버리면 그 발화가 사라집니다 —
            // 재연결 경로가 같은 이유로 같은 일을 합니다.
            context.accumulator.drain(context.streamOriginMs)?.let { persistUtterance(context, it) }
            context.terminal = true
            contexts.remove(sessionId, context)
        }

        runCatching { context.connection?.close() }
        sealAudio(context, finalChunkSeq)
        try {
            lifecycleHandler.complete(sessionId)
            metrics.sessionCompleted(context.elapsed())
            // **집계가 운영에서 보이는 유일한 창구다.** 배치별 로그는 DEBUG 라 로컬에서만 켜지고,
            // 위 ERROR 둘은 「났을 때」만 찍혀 「한 번도 안 났다」와 「로그가 안 붙었다」가 안 갈린다.
            // 세션당 한 줄이라 부피가 안 늘고, 정상일 때의 분포까지 남는다.
            log.info(
                "전사 stream 완료: userId={}, sessionId={}, durationMs={}, audioBytes={}, segmentCount={}, " +
                    "batches={}, endMarkers={}, maxMarkersPerBatch={}, discardedPartials={}, longestUtteranceMs={}",
                context.userId,
                sessionId,
                context.elapsed().toMillis(),
                context.totalAudioBytes,
                context.persistedSegmentCount,
                context.batches,
                context.endMarkers,
                context.maxMarkersPerBatch,
                context.discardedPartials,
                context.longestUtteranceMs,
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
            // **끝나지 않은 발화를 마저 저장한다.** `<end>` 는 침묵에서 나오므로 쉬지 않고
            // 말하면 안 온다. 그 상태로 끊기면 그때까지 확정된 토큰이 **통째로 사라진다** —
            // 50초를 이어 말한 사람의 말이 한 줄도 안 남는다. 실제로 그랬다.
            context.accumulator.drain(context.streamOriginMs)?.let { persistUtterance(context, it) }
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

    private fun handleProviderEvent(context: RuntimeContext, streamSeq: Int, event: SonioxRealtimeTranscriptionEvent) {
        if (contexts[context.sessionId] !== context) return
        context.lock.withLock {
            if (context.terminal) return
            // 교체된 소켓이 뒤늦게 보내는 이벤트는 버립니다. 안 그러면 죽은 커넥션의 Closed가
            // 방금 살려낸 세션을 다시 죽입니다.
            if (streamSeq != context.providerStreamSeq) return
            when (event) {
                is SonioxRealtimeTranscriptionEvent.Tokens -> acceptTokens(context, event)

                // finalize 응답이 끝났습니다. stop 이 이것을 기다립니다.
                is SonioxRealtimeTranscriptionEvent.Finished -> {
                    context.providerFinished = true
                    signalIfDrained(context)
                }

                is SonioxRealtimeTranscriptionEvent.Error -> {
                    // 우리가 끝내는 중이면 업체의 종료는 예상된 것이다. 되살리지 않는다
                    if (context.closing) return
                    val detail = "providerCode=${event.code}, providerMessage=${event.message}"
                    // **가르는 기준은 「누가 보냈나」가 아니라 「다시 열면 답이 달라지나」다.**
                    // transport 가 죽은 것은 당연히 재연결이고, 업체가 보낸 것 중에도
                    // 유휴 타임아웃·스트림 상한·일시 장애는 다시 열면 달라진다 (APP-479).
                    // 예전에는 업체 코드를 전부 치명으로 보내 5시간 회의가 상한에서 죽었다.
                    if (event.code == SonioxRealtimeTranscriptionClient.CONNECTION_ERROR_CODE ||
                        event.retryable
                    ) {
                        reconnectOrFailLocked(context, detail = detail)
                    } else {
                        failProviderLocked(context, detail = detail)
                    }
                }

                is SonioxRealtimeTranscriptionEvent.Closed -> {
                    // **finished 뒤에는 업체가 소켓을 닫는다.** 그것을 장애로 읽으면 방금
                    // 정상 종료한 세션을 재연결하려 든다
                    if (context.closing) return
                    reconnectOrFailLocked(
                        context,
                        detail = "providerStatusCode=${event.statusCode}, providerReason=${event.reason}",
                    )
                }
            }
        }
    }

    /**
     * 토큰을 누적기에 넣고, 화면과 저장을 가릅니다.
     *
     * **비확정은 화면으로만 나갑니다.** 값이 바뀔 때마다 UPDATE가 나가고 어느 것도 최종이
     * 아니게 되기 때문입니다. 저장은 발화가 끝났을 때 한 번입니다.
     */
    private fun acceptTokens(context: RuntimeContext, event: SonioxRealtimeTranscriptionEvent.Tokens) {
        // 한 응답에 표시가 여럿인 것은 **정상이다** — 두 사람이 거의 동시에 말을 맺으면
        // 그렇게 온다. 예전에는 그때 앞 발화를 잃어서 ERROR 를 찍었다 (APP-476).
        // 집계는 남긴다. 이 값이 곧 「이 회의에서 사람들이 얼마나 겹쳐 말했나」다.
        val markers = event.tokens.count { it.isMarker }
        context.batches++
        context.endMarkers += markers
        context.maxMarkersPerBatch = maxOf(context.maxMarkersPerBatch, markers)
        val result = context.accumulator.accept(event.tokens, context.streamOriginMs)
        if (result.discardedPartials > 0) {
            // **말이 사라지는 경로를 여기서 잡는다.** 되돌릴 수 없는 유실이라 `ERROR` 다 —
            // 재시도도 폴백도 없고, 사라진 말은 영영 안 돌아온다 (rule `logging`).
            // 평소에는 한 줄도 안 찍힌다. **찍히는 순간이 곧 신호다.**
            // **말은 안 싣는다** — 개수만으로 판정에 충분하다.
            context.discardedPartials += result.discardedPartials
            log.error(
                "확정 전에 발화가 끝나 화면의 말을 버립니다: sessionId={}, discardedTokens={}",
                context.sessionId,
                result.discardedPartials,
            )
        }
        // **전부 저장한다.** 하나만 꺼내면 나머지가 사라진다.
        //
        // **중간에 죽으면 멈춘다.** `persistUtterance` 는 저장에 실패하면 `failLocked` 로
        // 세션을 끝내는데, 그 뒤로도 루프가 돌면 이미 봉인된 세션에 행이 더 들어간다.
        // 소켓은 `emit` 이 막지만 노트 토픽은 그보다 먼저 나가서, 방금 오류를 받고 내려간
        // 회의의 전사 한 줄이 다른 사람 화면에 뜬다.
        for (utterance in result.completed) {
            if (context.terminal) return
            persistUtterance(context, utterance)
        }
        // **저장보다 뒤다. 여기서는 순서가 전부다.**
        //
        // 표시 뒤에 남은 토큰은 **다음 발화의 첫 글자**다. 클라이언트는 final 을 받으면
        // **`utteranceId` 를 안 보고** 살아 있는 partial 을 비운다 (heymoa-web
        // `transcript-reducer` 의 final 분기 — id 는 최신성을 안 뜻해서 그렇게 짰다).
        // 그래서 final 앞에 보내면 그 글자가 곧바로 지워지고 **다음 응답까지 입력줄이 빈다.**
        // 실측 배치 간격이 288ms 다.
        //
        // **id 회전은 화면이 아니라 계약을 맞춘다.** 계약이 `confirmedText` 를 「이 발화가
        // 끝날 때까지 안 바뀐다」로 정의하는데(asyncapi `PartialEvent`), 끝난 발화의 id 로
        // 다음 발화의 글자를 보내면 같은 id 아래에서 그 값이 갈아치워진다.
        //
        // 둘을 섞지 마라 — 「id 만 새로 주면 화면이 안 지운다」로 읽으면 이 호출을 다시
        // 위로 올리게 되고, 클라이언트가 id 를 안 보므로 그때 결함이 그대로 돌아온다.
        emitPartial(context, result.confirmedText, result.pendingText)
    }

    /**
     * 발화 한 행을 저장하고 화면·노트 토픽으로 내보냅니다.
     *
     * **좌표를 여기서 안 더합니다.** 누적기가 스트림 원점을 이미 더했습니다.
     */
    private fun persistUtterance(context: RuntimeContext, utterance: UtteranceAccumulator.Utterance) {
        val utteranceId = context.activeUtteranceId
        val result = try {
            persistTranscriptSegmentHandler(
                PersistTranscriptSegmentCommand(
                    sessionId = context.sessionId,
                    text = utterance.text,
                    startedAtMs = utterance.startedAtMs,
                    endedAtMs = utterance.endedAtMs,
                    tokens = runCatching { objectMapper.writeValueAsString(utterance.tokens) }.getOrNull(),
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
        context.longestUtteranceMs =
            maxOf(context.longestUtteranceMs, utterance.endedAtMs - utterance.startedAtMs)
        context.hasActivePartial = false
        // 발화가 끝났으니 다음 발화는 새 id 입니다. 클라이언트가 이 id 의 final 을 받아야
        // 화면에 띄운 partial 을 지웁니다.
        context.activeUtteranceId = TSID.Factory.getTsid().toString()
        metrics.completedLatency(context.elapsed())
        publishTopicEvent(
            NoteTranscriptFinalEvent(
                noteId = context.noteId,
                transcriptionSessionId = context.sessionId,
                segmentId = result.segmentId,
                utteranceId = utteranceId,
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
                utteranceId = utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
                // 실시간에는 항상 비어 있습니다. 화자는 PRO-32가 회의 뒤에 채웁니다.
                speakerLabel = null,
            ),
        )
    }

    /**
     * 스트림을 엽니다. **원점을 여기서 확정합니다** — 토큰의 `start_ms` 는 스트림마다 0부터라
     * 그 스트림이 회의 축 어디서 시작했는지를 함께 들고 있어야 합니다.
     *
     * 되밀기를 안 하므로 이 값은 **항상 앞으로만** 갑니다.
     */
    private fun openProviderStream(context: RuntimeContext, streamSeq: Int): SonioxRealtimeTranscriptionConnection {
        context.streamOriginMs = context.noteOffsetMs + MeetingAxis.toMeetingMs(
            captureSamples = context.elapsedCaptureSamples(),
            sampleRate = CaptureContract.SAMPLE_RATE,
            noteOffsetMs = 0,
        )
        return sonioxClient.connect(CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) { event ->
            handleProviderEvent(context, streamSeq, event)
        }
    }

    /**
     * **발행 규칙은 그대로입니다** — 둘 다 비면 안 보냅니다. 계약이 `minLength` 를 안 거는 것과
     * 어긋나 보이지만 다른 층입니다: 여기는 무엇을 보낼지, 계약은 무엇을 받아들일지를 정합니다.
     * 규칙이 흔들려도 client 파싱이 안 끊기게 하려고 형식을 느슨히 둔 것입니다.
     */
    private fun emitPartial(context: RuntimeContext, confirmedText: String, pendingText: String) {
        // **끝난 세션은 아무것도 안 내보낸다.** 소켓은 `emit` 이 막지만 노트 토픽은
        // `publishTopicEvent` 가 그대로 통과시킨다 — 여기서 막지 않으면 방금 오류를 받고
        // 내려간 회의의 글자가 다른 사람 화면에 뜬다.
        //
        // 부르는 쪽 루프의 검사로는 모자란다. 검사가 루프 **안**에 있어서 마지막 발화가
        // 실패하면 재검사 없이 루프가 끝나고 여기까지 온다.
        if (context.terminal) return
        if (confirmedText.isBlank() && pendingText.isBlank()) return
        context.hasActivePartial = true
        if (!context.firstPartialRecorded) {
            context.firstPartialRecorded = true
            metrics.firstPartial(context.elapsed())
        }
        publishTopicEvent(
            NoteTranscriptPartialEvent(
                noteId = context.noteId,
                transcriptionSessionId = context.sessionId,
                utteranceId = context.activeUtteranceId,
                confirmedText = confirmedText,
                pendingText = pendingText,
            ),
        )
        emit(
            context,
            TranscriptionStreamEvent.Partial(
                utteranceId = context.activeUtteranceId,
                confirmedText = confirmedText,
                pendingText = pendingText,
            ),
        )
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
            openProviderStream(context, streamSeq)
        } catch (reconnectFailure: Exception) {
            context.reconnecting = false
            metrics.providerReconnectFailed()
            failProviderLocked(context, reconnectFailure, detail)
            return
        }
        context.providerStreamSeq = streamSeq
        context.connection = connection
        // 끊긴 스트림이 <end> 없이 남긴 확정 토큰을 마저 저장합니다. 버리면 그 발화가 사라집니다.
        context.accumulator.drain(context.streamOriginMs)?.let { persistUtterance(context, it) }
        // **위 저장이 실패했으면 세션은 이미 끝났습니다.** 그대로 내려가면 방금 죽은 세션에
        // 「재연결 완료」 INFO와 성공 메트릭이 남아, 나중에 로그를 읽는 사람이 살아난 줄 압니다.
        if (context.terminal) return
        // 발화 상태만 내리고 activeUtteranceId는 여기서 손대지 않습니다. 낼 발화가 있었으면
        // 바로 위 `persistUtterance`가 이미 회전시켰고, 없었으면 그 발화가 **아직 `<end>`를 못
        // 받은 것**이라 새 이름표를 붙일 이유가 없습니다.
        //
        // 이어지는 것은 **경계이지 글자가 아닙니다** — `drain`은 어느 쪽이든 누적 텍스트를
        // 비우므로 재연결 뒤 `confirmedText`가 앞을 이어받지 않습니다.
        //
        // **클라이언트가 id로 지우는 것이 아닙니다** — final을 받으면 id와 무관하게 살아 있는
        // partial을 비웁니다(heymoa-web `transcript-reducer`). 예전 주석이 그 반대로 적혀
        // 있었는데, 그것을 근거로 삼으면 여기 판단이 틀린 전제 위에 서게 됩니다.
        context.hasActivePartial = false
        context.reconnecting = false
        // **연달아 3회가 상한이지 평생 3회가 아니다.** 업체 스트림 상한(APP-479)은 긴 회의라면
        // 반드시 닿으므로, 안 되돌리면 긴 회의가 네 번째 상한에서 죽는다.
        context.reconnectAttempts = 0
        emitCaptureStateLocked(context, TranscriptionStreamEvent.CaptureState.State.LIVE)
        metrics.providerReconnectSucceeded()
        log.info(
            "전사 provider 재연결 완료: userId={}, sessionId={}, attempt={}, audioBytes={}, originMs={}",
            context.userId,
            context.sessionId,
            context.reconnectAttempts,
            context.totalAudioBytes,
            context.streamOriginMs,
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
        // **`terminal` 만으로는 모자란다.** 그 깃발은 아래 저장이 끝난 뒤에 서는데, 그
        // 저장이 실패하면 `persistUtterance` 가 여기를 다시 부른다. 그때 깃발이 아직 안
        // 서 있어서 뒷정리가 통째로 두 번 돈다 — 봉인·중단 처리·실패 로그가 두 벌 남고,
        // 중단 카운터가 부풀고, 브라우저가 오류를 두 번 받는다.
        //
        // 깃발을 저장 앞으로 옮기면 안 된다. 그러면 저장은 되는데 `emit` 이 막혀 그 발화가
        // 화면에 안 뜬다 — 아래 주석이 말하는 50초 사고가 그 모양이다.
        if (context.terminal || context.failing) return
        context.failing = true
        // **끝나지 않은 발화를 마저 저장한다.** `<end>` 는 침묵에서 나오므로 쉬지 않고
        // 말하면 안 온다. 그 상태로 끊기면 그때까지 확정된 토큰이 **통째로 사라진다** —
        // 50초를 이어 말한 사람의 말이 한 줄도 안 남는다. 실제로 그랬다.
        context.accumulator.drain(context.streamOriginMs)?.let { persistUtterance(context, it) }
        context.terminal = true
        context.closing = true
        contexts.remove(context.sessionId, context)
        runCatching { context.connection?.close() }
        // **실패로 끝나도 안 나간 소리를 마저 올린다 (APP-479).** 위에서 발화를 마저 저장하는
        // 것과 같은 이유다 — 여기서 안 내면 버퍼의 최대 30초를 **아무도 안 낸다.**
        // `stop`·`disconnect`·종료 훅에는 있는데 이 경로에만 없었다.
        //
        // **봉인 앞이어야 한다.** 봉인이 `audioSamples` 를 읽으므로 뒤에 두면 방금 올린 것이
        // 안 잡힌다. 예외는 삼킨다 — 여기서 새어 나가면 봉인·중단 처리가 통째로 건너뛰어져
        // 세션이 ACTIVE 로 매달린다.
        runCatching { drainAudio(context) }
            .onFailure { log.error("중단 경로 오디오 flush 실패: sessionId={}", context.sessionId, it) }
        // **올라간 소리를 봉인한다.** 안 하면 `audio_retained` 가 false 로 남아, S3 에 조각이
        // 멀쩡히 있는데도 화자 분리가 「소리가 없어 건너뜁니다」로 지나간다. 실제로 그랬다.
        // `finalChunkSeq` 는 없다 — 정상 종료가 아니므로 TRUNCATED 가 맞다.
        sealAudio(context, finalChunkSeq = null)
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
                "audioBytes={}, segmentCount={}, batches={}, endMarkers={}, maxMarkersPerBatch={}, " +
                "discardedPartials={}, longestUtteranceMs={}"
        val arguments = arrayOf<Any?>(
            context.userId,
            context.sessionId,
            reason,
            code,
            detail,
            context.elapsed().toMillis(),
            context.totalAudioBytes,
            context.persistedSegmentCount,
            context.batches,
            context.endMarkers,
            context.maxMarkersPerBatch,
            context.discardedPartials,
            context.longestUtteranceMs,
        )
        // **우리 쪽이 잘못해 회의를 잃은 것만 ERROR 다.** 브라우저가 끊거나 잘못 보낸 것은
        // 우리가 할 일이 없으므로 WARN 이다 — 섞으면 ERROR 가 잡음이 되어 안 보게 된다.
        val ours = reason == TranscriptionSessionEndReason.INTERNAL_ERROR ||
            reason == TranscriptionSessionEndReason.STT_PROVIDER_ERROR ||
            reason == TranscriptionSessionEndReason.READY_TIMEOUT
        when {
            ours && exception != null -> log.error(message, *arguments, exception)
            ours -> log.error(message, *arguments)
            exception != null -> log.warn(message, *arguments, exception)
            else -> log.warn(message, *arguments)
        }
    }

    private class RuntimeContext(
        val sessionId: String,
        val userId: String,
        val emit: (TranscriptionStreamEvent) -> Unit,
    ) {
        val lock = ReentrantLock()
        val drained = lock.newCondition()
        val createdAtNanos = System.nanoTime()

        /** 확정은 모으고 비확정은 갈아 끼웁니다. 이 세션의 저장 판단이 전부 여기 있습니다. */
        val accumulator = UtteranceAccumulator()

        /**
         * 마지막으로 소리가 온 시각 (APP-479). **눌러 쓰지 않습니다** — `lastTouchedAtNanos`
         * 는 DB 쓰기를 줄이려고 15초 스로틀이 걸려 있어 「지금 조용한가」를 못 답합니다.
         * `nanoTime()` 대입은 공짜라 조각마다 그대로 갱신합니다.
         */
        var lastAudioAtNanos = System.nanoTime()

        /**
         * 이 세션의 **첫** 조각이 온 시각. `0` 이면 소리가 아예 안 왔습니다.
         *
         * 조각마다 갱신하지 않습니다 — 갱신하면 [headMs] 가 늘 0 이 되어 **앞이 잘린 것을
         * 못 봅니다.** 재연결로도 리셋되지 않습니다(`captureOriginSamples` 와 같은 분기).
         */
        var firstAudioAtNanos = 0L

        /** 이 노트에서 앞선 세션들의 길이 합. `activate` 가 확정합니다. */
        var noteOffsetMs = 0L

        /** 지금 열린 스트림이 회의 축 어디서 시작했나. 토큰의 `start_ms` 에 이 값을 더합니다. */
        var streamOriginMs = 0L

        /** finalize 응답이 끝났나. stop 이 이것을 기다립니다. */
        var providerFinished = false

        /** 이 세션의 첫 조각이 실은 캡처 위치. `-1` 이면 아직 아무 조각도 안 왔습니다. */
        var captureOriginSamples = -1L
        var lastCaptureSamples = 0L

        /** lock 밖에서 읽습니다 — 재연결이 lock을 오래 잡는 동안 audio가 줄 서지 않게 하려는 것입니다. */
        @Volatile
        var reconnecting = false

        var activeUtteranceId: String = TSID.Factory.getTsid().toString()
        lateinit var noteId: String
        var connection: SonioxRealtimeTranscriptionConnection? = null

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

        /** 지금까지 받은 가장 큰 조각 번호. 봉인이 이것을 브라우저가 말한 번호와 대조합니다. */
        var highestChunkSeq = -1

        /** `last_chunk_at` 을 마지막으로 쓴 시각. 조각마다 쓰면 초당 10번이라 눌러 둡니다. */
        var lastTouchedAtNanos = 0L

        /** 마지막으로 보낸 상태. 회복하면 사라지고 **조회 응답에 안 남는다**. */
        var captureState = TranscriptionStreamEvent.CaptureState.State.LIVE
        var ackedThroughChunkSeq = -1
        var reconnectAttempts = 0
        var activatedAtNanos = createdAtNanos
        var totalAudioBytes = 0L
        var persistedSegmentCount = 0L

        /**
         * 이 세션이 S3 에 남긴 오브젝트 수와 못 남긴 수.
         *
         * 봉인 로그가 이 둘을 싣는다. `totalAudioBytes` 는 **받은** 바이트라 「소리가 실제로
         * 남았나」에 답하지 못한다 — 적재가 통째로 실패해도 그 값은 그대로 오른다.
         */
        var audioObjectsStored = 0
        var audioObjectsFailed = 0
        var awaitingStopCommit = false
        var closing = false

        /** 업체 응답을 몇 번 받았나. 아래 넷의 분모다. */
        var batches = 0

        /** 발화 끝 표시를 몇 번 받았나. 말투에 따라 26초에 한 번 ~ 2.8초에 한 번까지 벌어진다. */
        var endMarkers = 0

        /** **한 응답에 발화 끝이 최대 몇 개였나.** 2 이상이면 앞 발화가 버려졌다. */
        var maxMarkersPerBatch = 0

        /** 발화 끝에서 버린 비확정 토큰 수. 0 이 아니면 화면의 말이 저장 없이 사라졌다. */
        var discardedPartials = 0

        /** 가장 긴 발화. 이어 말하면 분 단위가 나오고, 그동안 확정이 하나도 안 남는다. */
        var longestUtteranceMs = 0L
        var terminal = false

        /**
         * 뒷정리가 도는 중이다.
         *
         * [terminal] 은 남은 발화를 저장한 **뒤에** 서므로 그 사이가 비어 있다. 저장이
         * 실패하면 그 틈으로 `failLocked` 가 다시 들어와 전부 두 번 돈다. 이 값이 그 틈을 막는다.
         */
        var failing = false
        var firstPartialRecorded = false
        var hasActivePartial = false

        /** finalize 를 보냈고 그 응답이 끝났는가. stop 이 이것을 기다립니다. */
        fun isDrained(): Boolean = providerFinished

        /**
         * 이 세션이 지금까지 흘러온 캡처 샘플. 스트림 원점을 계산합니다.
         *
         * 첫 조각의 위치를 원점으로 잡습니다 — AudioWorklet 의 `currentFrame` 은 컨텍스트가
         * 만들어진 뒤로 계속 오르는 값이라 세션의 첫 조각이 이미 큰 수를 싣고 옵니다.
         */
        fun elapsedCaptureSamples(): Long =
            if (captureOriginSamples < 0) 0 else (lastCaptureSamples - captureOriginSamples).coerceAtLeast(0)

        fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - activatedAtNanos)

        /**
         * 활성화부터 첫 조각까지. **앞이 잘렸으면 여기 나옵니다.**
         *
         * 소리가 모자랄 때 「머리인가 꼬리인가」를 봉인 로그 한 줄에서 갈라야 합니다.
         * 그게 안 되면 세그먼트를 하나씩 대조하는 수밖에 없고, 그 대조는 며칠이 걸립니다.
         */
        fun headMs(): Long =
            if (firstAudioAtNanos == 0L) 0 else Duration.ofNanos(firstAudioAtNanos - activatedAtNanos).toMillis()

        /** 마지막 조각부터 봉인까지. **뒤가 잘렸으면 여기 나옵니다.** */
        fun tailMs(): Long =
            if (firstAudioAtNanos == 0L) 0 else Duration.ofNanos(System.nanoTime() - lastAudioAtNanos).toMillis()
    }

    companion object {
        private const val INITIAL_PROVIDER_STREAM_SEQ = 0

        /**
         * 연속 실패 상한입니다. 확정 전사가 하나라도 오면 0으로 되돌아갑니다.
         * provider가 열자마자 닫는 상황(quota 소진 등)에서 유료 API를 무한히 두드리지 않게 합니다.
         */
        private const val MAX_RECONNECT_ATTEMPTS = 3

        /** `last_chunk_at` 을 쓰는 최소 간격. */
        private val TOUCH_INTERVAL_NANOS = Duration.ofSeconds(15).toNanos()

        private const val PCM_SAMPLE_BYTES = CaptureContract.BYTES_PER_SAMPLE

        /**
         * 바이트로 시각을 계산하던 상수(`PCM_BYTES_PER_MILLISECOND`)가 사라졌습니다 (APP-417).
         * 토큰이 자기 시각을 들고 옵니다.
         */
        private const val MAX_PROVIDER_AUDIO_CHUNK_BYTES = CaptureContract.MAX_FRAME_BYTES.toLong()
    }
}
