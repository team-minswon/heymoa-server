package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeMessageCodec
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionClient
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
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
            elevenLabsClient.connect { event -> handleProviderEvent(context, INITIAL_GENERATION, event) }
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

    fun receiveAudio(sessionId: String, audio: ByteArray) {
        val context = requireContext(sessionId, "RECEIVE_AUDIO")
        // 재연결은 lock을 최대 connectTimeout만큼 잡는다. 그동안 도착한 frame을 lock에 줄 세우면
        // non-fair lock이 풀리는 순서를 보장하지 않아 provider에 뒤섞인 오디오가 들어간다.
        // 그래서 버리되, 전사 타임라인이 앞당겨지지 않도록 byte 수는 세어 두었다가
        // 재연결이 끝날 때 totalAudioBytes에 합산한다.
        if (context.reconnecting) {
            context.droppedAudioBytes.addAndGet(audio.size.toLong())
            return
        }
        context.lock.withLock {
            if (context.closing || context.terminal) return
            val maxAudioFrameBytes = minOf(
                properties.websocket.maxBinaryMessageSize.toBytes(),
                MAX_PROVIDER_AUDIO_CHUNK_BYTES,
            )
            if (audio.isEmpty() || audio.size % PCM_SAMPLE_BYTES != 0 || audio.size > maxAudioFrameBytes) {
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
                // 죽은 소켓에 쓰면 여기로 온다. Closed callback보다 이 경로가 먼저 도달할 수 있어
                // 둘 다 재연결로 보내야 한다 — 한쪽만 고치면 frame 타이밍에 따라 절반만 고쳐진다.
                reconnectOrFailLocked(context, exception, "audioSendFailed")
                return
            }
            context.totalAudioBytes += audio.size
            context.uncommittedAudioBytes += audio.size
            metrics.audioReceived(audio.size)
        }
    }

    fun commit(sessionId: String) {
        val context = requireContext(sessionId, "COMMIT")
        context.lock.withLock {
            if (!context.closing && !context.terminal) commitLocked(context, awaitDrain = false)
        }
    }

    fun stop(sessionId: String) {
        val context = requireContext(sessionId, "STOP")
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
        val context = contexts.remove(sessionId) ?: return
        context.lock.withLock {
            if (context.terminal) return
            context.terminal = true
            context.closing = true
        }
        runCatching { context.connection?.close() }
        try {
            lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        } catch (exception: Exception) {
            log.error("전사 stream 연결 종료 상태 저장 실패: sessionId={}", sessionId, exception)
            throw exception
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
            if (awaitDrain) context.awaitingStopCommit = false
            reconnectOrFailLocked(context, exception, "commitFailed")
            false
        }
    }

    private fun handleProviderEvent(
        context: RuntimeContext,
        generation: Int,
        event: ElevenLabsRealtimeTranscriptionEvent,
    ) {
        if (contexts[context.sessionId] !== context) return
        context.lock.withLock {
            if (context.terminal) return
            // 교체된 소켓이 뒤늦게 보내는 이벤트는 버린다. 안 그러면 죽은 커넥션의 Closed가
            // 방금 살려낸 세션을 다시 죽인다.
            if (generation != context.connectionGeneration) return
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
                    // transport가 죽은 것만 재연결한다. provider가 보낸 protocol error
                    // (auth_error·quota_exceeded 등)는 다시 열어도 같은 답이 오므로 치명 처리한다.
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

    private fun createPendingFinal(context: RuntimeContext): PendingFinal {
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
        // 확정 전사가 왔다는 건 현재 커넥션이 살아 있다는 뜻이다. 상한은 "연속 실패"에만 걸어야
        // 긴 회의에서 오래전 재연결 이력 때문에 복구를 포기하는 일이 없다.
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
                transcriptionSessionId = result.transcriptionSessionId,
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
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
     * provider 소켓이 죽었을 때 도메인 세션을 끝내지 않고 커넥션만 새로 연다.
     *
     * 종료 코드나 경과 시간이 아니라 "소켓이 죽었다"를 트리거로 쓰기 때문에 세션 시간 상한,
     * provider의 임의 세션 회수, 네트워크 순단이 모두 같은 경로로 처리된다.
     * 재연결에 실패하거나 상한을 넘기면 그때 기존처럼 세션을 중단한다.
     */
    private fun reconnectOrFailLocked(context: RuntimeContext, exception: Exception? = null, detail: String? = null) {
        if (context.terminal) return
        if (context.closing || context.reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            failProviderLocked(context, exception, detail)
            return
        }
        context.reconnectAttempts++
        context.reconnecting = true
        runCatching { context.connection?.close() }
        context.connection = null
        val generation = context.connectionGeneration + 1
        log.warn(
            "전사 provider 재연결 시도: userId={}, sessionId={}, attempt={}, detail={}, durationMs={}",
            context.userId,
            context.sessionId,
            context.reconnectAttempts,
            detail,
            context.elapsed().toMillis(),
        )
        val connection = try {
            elevenLabsClient.connect { event -> handleProviderEvent(context, generation, event) }
        } catch (reconnectFailure: Exception) {
            context.reconnecting = false
            metrics.providerReconnectFailed()
            failProviderLocked(context, reconnectFailure, detail)
            return
        }
        context.connectionGeneration = generation
        context.connection = connection
        // 옛 세션은 이 commit들에 영영 응답하지 못한다. 안 비우면 이후 stop()이
        // final drain timeout까지 기다렸다가 실패한다.
        context.pendingCommits.clear()
        context.awaitingStopCommit = false
        // 새 소켓은 옛 발화를 모른다. partial을 이어 붙이지 않도록 발화를 새로 연다.
        context.hasActivePartial = false
        context.activeUtteranceId = TSID.Factory.getTsid().toString()
        // 확정되지 못한 채 옛 소켓과 함께 사라진 구간 + 재연결 창에서 버린 frame.
        // 둘 다 전사에는 없지만 타임라인에는 있어야 뒤 segment의 시각이 앞당겨지지 않는다.
        context.totalAudioBytes += context.droppedAudioBytes.getAndSet(0)
        context.uncommittedAudioBytes = 0
        context.lastCommitEndedAtMs = context.totalAudioBytes / PCM_BYTES_PER_MILLISECOND
        context.reconnecting = false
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

        /** 재연결 창에서 버린 frame의 byte 수. lock 밖에서 더해지므로 atomic이다. */
        val droppedAudioBytes = AtomicLong()

        /** lock 밖에서 읽는다 — 재연결이 lock을 오래 잡는 동안 audio가 줄 서지 않게 하려는 것이다. */
        @Volatile
        var reconnecting = false

        var activeUtteranceId: String = TSID.Factory.getTsid().toString()
        lateinit var noteId: String
        var connection: ElevenLabsRealtimeTranscriptionConnection? = null
        var connectionGeneration = INITIAL_GENERATION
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
        private const val INITIAL_GENERATION = 0

        /**
         * 연속 실패 상한이다. 확정 전사가 하나라도 오면 0으로 되돌아간다.
         * provider가 열자마자 닫는 상황(quota 소진 등)에서 유료 API를 무한히 두드리지 않게 한다.
         */
        private const val MAX_RECONNECT_ATTEMPTS = 3

        private const val PCM_SAMPLE_BYTES = 2
        private const val PCM_BYTES_PER_MILLISECOND =
            ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * PCM_SAMPLE_BYTES / 1_000L
        private const val MAX_PROVIDER_AUDIO_CHUNK_BYTES =
            ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * PCM_SAMPLE_BYTES.toLong()
    }
}
