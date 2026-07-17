package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionClient
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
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
) {
    private val contexts = ConcurrentHashMap<String, RuntimeContext>()

    fun connect(userId: String, sessionId: String, emit: (TranscriptionStreamEvent) -> Unit) {
        logger.info("전사 stream 연결 시작: sessionId={}, userId={}", sessionId, userId)
        val context = RuntimeContext(sessionId, emit)
        if (contexts.putIfAbsent(sessionId, context) != null) {
            throw DuplicateTranscriptionConnectionException()
        }
        try {
            lifecycleHandler.requireConnectable(userId, sessionId)
        } catch (exception: Exception) {
            contexts.remove(sessionId, context)
            throw exception
        }

        val providerStartedAt = System.nanoTime()
        val connection = try {
            elevenLabsClient.connect { event -> handleProviderEvent(context, event) }
        } catch (exception: Exception) {
            metrics.providerConnectFailed()
            logger.warn("전사 provider 연결 실패: sessionId={}", sessionId, exception)
            fail(
                context,
                TranscriptionSessionEndReason.STT_PROVIDER_ERROR,
                TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED,
                "실시간 전사 서버에 연결하지 못했습니다.",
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
        metrics.providerReady(Duration.ofNanos(System.nanoTime() - providerStartedAt))

        try {
            lifecycleHandler.activate(userId, sessionId)
            context.activatedAtNanos = System.nanoTime()
            emit(context, TranscriptionStreamEvent.Connected(sessionId))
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
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        context.lock.withLock {
            if (context.closing || context.terminal) return
            val maxAudioFrameBytes = properties.websocket.maxBinaryMessageSize.toBytes()
            if (audio.isEmpty() || audio.size % PCM_SAMPLE_BYTES != 0 || audio.size > maxAudioFrameBytes) {
                failLocked(
                    context,
                    TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR,
                    TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                    "PCM 오디오 frame은 비어 있지 않은 짝수 byte이며 허용된 최대 크기 이하여야 합니다.",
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
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        context.lock.withLock {
            if (!context.closing && !context.terminal) commitLocked(context, awaitDrain = false)
        }
    }

    fun stop(sessionId: String) {
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        var remainingNanos = properties.elevenlabs.finalDrainTimeout.toNanos()
        context.lock.withLock {
            if (context.terminal) return
            context.closing = true
            logger.info(
                "TRANSCRIPTION_DIAG stop 시작: sessionId={}, totalAudioBytes={}, uncommittedAudioBytes={}, " +
                    "pendingFinals={}, awaitingStopCommit={}, hasActivePartial={}",
                sessionId,
                context.totalAudioBytes,
                context.uncommittedAudioBytes,
                context.pendingFinals.size,
                context.awaitingStopCommit,
                context.hasActivePartial,
            )
            val commitRequested = commitLocked(context, awaitDrain = true)
            logger.info(
                "TRANSCRIPTION_DIAG stop commit 결과: sessionId={}, commitRequested={}, terminal={}, " +
                    "pendingFinals={}, awaitingStopCommit={}",
                sessionId,
                commitRequested,
                context.terminal,
                context.pendingFinals.size,
                context.awaitingStopCommit,
            )
            while (!context.isDrained() && remainingNanos > 0 && !context.terminal) {
                remainingNanos = context.drained.awaitNanos(remainingNanos)
            }
            if (context.terminal) {
                logger.warn(
                    "TRANSCRIPTION_DIAG stop drain 중 terminal: sessionId={}, pendingFinals={}, awaitingStopCommit={}",
                    sessionId,
                    context.pendingFinals.size,
                    context.awaitingStopCommit,
                )
                return
            }
            if (!context.isDrained()) {
                logger.warn(
                    "TRANSCRIPTION_DIAG stop drain timeout: sessionId={}, pendingFinals={}, awaitingStopCommit={}",
                    sessionId,
                    context.pendingFinals.size,
                    context.awaitingStopCommit,
                )
                metrics.stopDrainTimeout()
                failLocked(
                    context,
                    TranscriptionSessionEndReason.STT_PROVIDER_ERROR,
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "전사 완료 응답을 기다리는 중 시간이 초과되었습니다.",
                )
                return
            }
            logger.info("TRANSCRIPTION_DIAG stop drain 완료: sessionId={}", sessionId)
            context.terminal = true
            contexts.remove(sessionId, context)
        }

        runCatching { context.connection?.close() }
        try {
            lifecycleHandler.complete(sessionId)
            metrics.sessionCompleted(context.elapsed())
            logger.info("TRANSCRIPTION_DIAG 세션 완료: sessionId={}", sessionId)
            emitDirect(context, TranscriptionStreamEvent.Completed(sessionId))
        } catch (exception: Exception) {
            logger.warn("TRANSCRIPTION_DIAG 세션 완료 저장 실패: sessionId={}", sessionId, exception)
            runCatching { lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) }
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
        lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        metrics.sessionInterrupted(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, context.elapsed())
    }

    fun clientProtocolError(sessionId: String) {
        val context = contexts[sessionId] ?: return
        fail(
            context,
            TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR,
            TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
            "지원하지 않는 STOMP message입니다.",
        )
    }

    private fun commitLocked(context: RuntimeContext, awaitDrain: Boolean): Boolean {
        if (
            context.uncommittedAudioBytes == 0L ||
            context.terminal ||
            (awaitDrain && !context.hasActivePartial)
        ) {
            return false
        }
        if (awaitDrain) context.awaitingStopCommit = true
        return try {
            requireNotNull(context.connection).commit()
            context.uncommittedAudioBytes = 0
            metrics.commit()
            true
        } catch (exception: Exception) {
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

                is ElevenLabsRealtimeTranscriptionEvent.Committed -> commitUtterance(context, event.text)

                is ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps -> completeUtterance(
                    context,
                    event.text,
                )

                is ElevenLabsRealtimeTranscriptionEvent.Error -> {
                    logger.warn(
                        "TRANSCRIPTION_DIAG ElevenLabs 오류: sessionId={}, code={}, message={}, closing={}, " +
                            "pendingFinals={}, awaitingStopCommit={}",
                        context.sessionId,
                        event.code,
                        event.message,
                        context.closing,
                        context.pendingFinals.size,
                        context.awaitingStopCommit,
                    )
                    failProviderLocked(context)
                }

                is ElevenLabsRealtimeTranscriptionEvent.Closed -> {
                    logger.warn(
                        "TRANSCRIPTION_DIAG ElevenLabs 연결 종료: sessionId={}, statusCode={}, reason={}, closing={}, " +
                            "pendingFinals={}, awaitingStopCommit={}",
                        context.sessionId,
                        event.statusCode,
                        event.reason,
                        context.closing,
                        context.pendingFinals.size,
                        context.awaitingStopCommit,
                    )
                    failProviderLocked(context)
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
        emit(context, TranscriptionStreamEvent.Partial(context.activeUtteranceId, text))
    }

    private fun commitUtterance(context: RuntimeContext, text: String) {
        val committedText = text.trim()
        if (context.unmatchedTimestampText == committedText) {
            context.unmatchedTimestampText = null
            if (context.closing) {
                logger.info(
                    "TRANSCRIPTION_DIAG timestamp 뒤 늦은 committed 무시: sessionId={}, awaitingStopCommit={}",
                    context.sessionId,
                    context.awaitingStopCommit,
                )
            }
            return
        }
        context.pendingFinals.addLast(createPendingFinal(context, committedText))
        context.hasActivePartial = false
        if (context.closing) {
            logger.info(
                "TRANSCRIPTION_DIAG stop committed 수신: sessionId={}, pendingFinals={}, awaitingStopCommit={}",
                context.sessionId,
                context.pendingFinals.size,
                context.awaitingStopCommit,
            )
        }
    }

    private fun createPendingFinal(context: RuntimeContext, text: String): PendingFinal {
        val endedAtMs = context.totalAudioBytes / PCM_BYTES_PER_MILLISECOND
        val pending = PendingFinal(
            utteranceId = context.activeUtteranceId,
            boundary = CommitBoundary(
                sequence = context.nextSequence++,
                startedAtMs = context.lastCommitEndedAtMs,
                endedAtMs = endedAtMs,
            ),
            committedText = text.trim(),
        )
        context.lastCommitEndedAtMs = endedAtMs
        context.activeUtteranceId = TSID.Factory.getTsid().toString()
        return pending
    }

    private fun completeUtterance(context: RuntimeContext, transcript: String) {
        val text = transcript.trim()
        // ElevenLabs는 timestamp와 committed 순서를 보장하지 않아 먼저 온 timestamp를 최종 결과로 취급한다.
        val pending = context.pendingFinals.removeFirstOrNull() ?: createPendingFinal(context, "").also {
            context.unmatchedTimestampText = text
            logger.info(
                "TRANSCRIPTION_DIAG timestamp final 단독 수신: sessionId={}, closing={}, awaitingStopCommit={}",
                context.sessionId,
                context.closing,
                context.awaitingStopCommit,
            )
        }
        context.uncommittedAudioBytes = 0
        context.hasActivePartial = false
        if (context.pendingFinals.isEmpty()) context.awaitingStopCommit = false
        if (text.isEmpty()) {
            metrics.transcriptEmpty()
            signalIfDrained(context)
            return
        }
        if (pending.committedText.isNotEmpty() && pending.committedText != text) {
            logger.debug(
                "ElevenLabs committed text가 timestamp final에서 보정됨: sessionId={}, sequence={}",
                context.sessionId,
                pending.boundary.sequence,
            )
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
            )
            return
        }
        metrics.completedLatency(context.elapsed())
        emit(
            context,
            TranscriptionStreamEvent.Final(
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
            ),
        )
        if (context.closing) {
            logger.info(
                "TRANSCRIPTION_DIAG stop timestamp final 처리: sessionId={}, pendingFinals={}, awaitingStopCommit={}",
                context.sessionId,
                context.pendingFinals.size,
                context.awaitingStopCommit,
            )
        }
        signalIfDrained(context)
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
            )
        }
    }

    private fun emitDirect(context: RuntimeContext, event: TranscriptionStreamEvent) {
        runCatching { context.emit(event) }
    }

    private fun failProviderLocked(context: RuntimeContext, exception: Exception? = null) {
        if (exception != null) logger.warn("ElevenLabs realtime 처리 실패: sessionId={}", context.sessionId, exception)
        failLocked(
            context,
            TranscriptionSessionEndReason.STT_PROVIDER_ERROR,
            TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
            "실시간 전사 처리에 실패했습니다.",
        )
    }

    private fun fail(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        message: String,
    ) {
        context.lock.withLock { failLocked(context, reason, code, message) }
    }

    private fun failLocked(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        message: String,
    ) {
        if (context.terminal) return
        context.terminal = true
        context.closing = true
        contexts.remove(context.sessionId, context)
        runCatching { context.connection?.close() }
        runCatching { lifecycleHandler.interrupt(context.sessionId, reason) }
        metrics.sessionInterrupted(reason, context.elapsed())
        emitDirect(context, TranscriptionStreamEvent.Error(code, message))
        context.drained.signalAll()
    }

    private data class CommitBoundary(val sequence: Long, val startedAtMs: Long, val endedAtMs: Long)

    private data class PendingFinal(val utteranceId: String, val boundary: CommitBoundary, val committedText: String)

    private class RuntimeContext(val sessionId: String, val emit: (TranscriptionStreamEvent) -> Unit) {
        val lock = ReentrantLock()
        val drained = lock.newCondition()
        val pendingFinals = ArrayDeque<PendingFinal>()
        val createdAtNanos = System.nanoTime()
        var activeUtteranceId: String = TSID.Factory.getTsid().toString()
        var connection: ElevenLabsRealtimeTranscriptionConnection? = null
        var activatedAtNanos = createdAtNanos
        var totalAudioBytes = 0L
        var uncommittedAudioBytes = 0L
        var lastCommitEndedAtMs = 0L
        var nextSequence = 1L
        var awaitingStopCommit = false
        var closing = false
        var terminal = false
        var firstPartialRecorded = false
        var hasActivePartial = false
        var unmatchedTimestampText: String? = null

        fun isDrained(): Boolean = !awaitingStopCommit && pendingFinals.isEmpty()

        fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - activatedAtNanos)
    }

    companion object {
        private const val PCM_SAMPLE_BYTES = 2
        private const val PCM_BYTES_PER_MILLISECOND = 48L
        private val logger = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    }
}
