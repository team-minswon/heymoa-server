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
            elevenLabsClient.connect { event -> handleProviderEvent(context, event) }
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
            try {
                requireNotNull(context.connection).sendAudio(audio)
            } catch (exception: Exception) {
                failProviderLocked(context, exception)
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
            failProviderLocked(context, exception)
            false
        }
    }

    private fun handleProviderEvent(context: RuntimeContext, event: ElevenLabsRealtimeTranscriptionEvent) {
        if (contexts[context.sessionId] !== context) return
        context.lock.withLock {
            if (context.terminal) return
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
                    failProviderLocked(
                        context,
                        detail = "providerCode=${event.code}, providerMessage=${event.message}",
                    )
                }

                is ElevenLabsRealtimeTranscriptionEvent.Closed -> {
                    if (context.ignoreProviderTermination) return
                    failProviderLocked(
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
        var activeUtteranceId: String = TSID.Factory.getTsid().toString()
        lateinit var noteId: String
        var connection: ElevenLabsRealtimeTranscriptionConnection? = null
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
        private const val PCM_SAMPLE_BYTES = 2
        private const val PCM_BYTES_PER_MILLISECOND =
            ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * PCM_SAMPLE_BYTES / 1_000L
        private const val MAX_PROVIDER_AUDIO_CHUNK_BYTES =
            ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * PCM_SAMPLE_BYTES.toLong()
    }
}
