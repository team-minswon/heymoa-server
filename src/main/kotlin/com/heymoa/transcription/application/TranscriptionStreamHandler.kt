package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionClient
import com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.min

@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    private val openAiClient: OpenAiRealtimeTranscriptionClient,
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
            logger.warn("전사 session 연결 권한/상태 확인 실패: sessionId={}", sessionId, exception)
            throw exception
        }

        val openAiStartedAt = System.nanoTime()
        val connection = try {
            openAiClient.connect { event -> handleOpenAiEvent(context, event) }
        } catch (exception: Exception) {
            metrics.openAiConnectFailed()
            logger.warn("전사 OpenAI 연결 실패: sessionId={}", sessionId, exception)
            fail(
                context,
                TranscriptionSessionEndReason.OPENAI_ERROR,
                TranscriptionStreamEvent.Code.OPENAI_CONNECTION_FAILED,
                "실시간 전사 서버에 연결하지 못했습니다.",
            )
            return
        }
        context.connection = connection
        metrics.openAiConnectSucceeded()
        metrics.openAiReady(Duration.ofNanos(System.nanoTime() - openAiStartedAt))
        logger.info(
            "전사 OpenAI 연결 완료: sessionId={}, elapsedMs={}",
            sessionId,
            Duration.ofNanos(System.nanoTime() - openAiStartedAt).toMillis(),
        )

        try {
            lifecycleHandler.activate(userId, sessionId)
            context.activatedAtNanos = System.nanoTime()
            emit(context, TranscriptionStreamEvent.Connected(sessionId))
            logger.info("전사 stream 활성화 완료: sessionId={}", sessionId)
        } catch (exception: Exception) {
            contexts.remove(sessionId, context)
            context.terminal = true
            runCatching { connection.close() }
            logger.warn("전사 stream 활성화 실패: sessionId={}", sessionId, exception)
            throw exception
        }
    }

    fun receiveAudio(sessionId: String, audio: ByteArray) {
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        context.lock.withLock {
            if (context.closing || context.terminal) return
            if (audio.isEmpty() || audio.size % PCM_SAMPLE_BYTES != 0) {
                failLocked(
                    context,
                    TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR,
                    TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                    "PCM 오디오 frame은 비어 있지 않은 짝수 byte여야 합니다.",
                )
                return
            }
            metrics.audioReceived(audio.size)
            var offset = 0
            while (offset < audio.size && !context.terminal) {
                val capacity = maxCommitBytes - context.uncommittedAudioBytes
                val chunkSize = min(capacity, audio.size - offset)
                val chunk = audio.copyOfRange(offset, offset + chunkSize)
                try {
                    requireNotNull(context.connection).appendAudio(chunk)
                } catch (exception: Exception) {
                    failLocked(
                        context,
                        TranscriptionSessionEndReason.OPENAI_ERROR,
                        TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                        "실시간 전사 처리에 실패했습니다.",
                    )
                    return
                }
                context.totalAudioBytes += chunkSize
                context.uncommittedAudioBytes += chunkSize
                offset += chunkSize
                if (context.uncommittedAudioBytes == maxCommitBytes) {
                    commitLocked(context)
                }
            }
        }
    }

    fun commit(sessionId: String) {
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        context.lock.withLock {
            if (!context.closing && !context.terminal) commitLocked(context)
        }
    }

    fun stop(sessionId: String) {
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        var remainingNanos = properties.openai.finalDrainTimeout.toNanos()
        context.lock.withLock {
            if (context.terminal) return
            context.closing = true
            commitLocked(context)
            while (!context.isDrained() && remainingNanos > 0 && !context.terminal) {
                remainingNanos = context.drained.awaitNanos(remainingNanos)
            }
            if (context.terminal) return
            if (!context.isDrained()) {
                metrics.stopDrainTimeout()
                failLocked(
                    context,
                    TranscriptionSessionEndReason.OPENAI_ERROR,
                    TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                    "전사 완료 응답을 기다리는 중 시간이 초과되었습니다.",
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
            emitDirect(context, TranscriptionStreamEvent.Completed(sessionId))
        } catch (exception: Exception) {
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
            "지원하지 않는 WebSocket message입니다.",
        )
    }

    private fun commitLocked(context: RuntimeContext): Boolean {
        if (context.uncommittedAudioBytes == 0 || context.terminal) return false
        val boundary = CommitBoundary(
            sequence = context.nextSequence++,
            startedAtMs = (context.totalAudioBytes - context.uncommittedAudioBytes) / PCM_BYTES_PER_MILLISECOND,
            endedAtMs = context.totalAudioBytes / PCM_BYTES_PER_MILLISECOND,
        )
        context.pendingCommits.addLast(boundary)
        context.uncommittedAudioBytes = 0
        return try {
            requireNotNull(context.connection).commit()
            metrics.commit()
            true
        } catch (exception: Exception) {
            failLocked(
                context,
                TranscriptionSessionEndReason.OPENAI_ERROR,
                TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                "실시간 전사 처리에 실패했습니다.",
            )
            false
        }
    }

    private fun handleOpenAiEvent(context: RuntimeContext, event: OpenAiRealtimeTranscriptionEvent) {
        if (contexts[context.sessionId] !== context) return
        context.lock.withLock {
            if (context.terminal) return
            when (event) {
                OpenAiRealtimeTranscriptionEvent.SessionCreated,
                OpenAiRealtimeTranscriptionEvent.SessionUpdated,
                -> Unit

                is OpenAiRealtimeTranscriptionEvent.AudioCommitted -> bindCommittedAudio(context, event.itemId)

                is OpenAiRealtimeTranscriptionEvent.Delta -> appendDelta(context, event)

                is OpenAiRealtimeTranscriptionEvent.Completed -> completeUtterance(context, event)

                is OpenAiRealtimeTranscriptionEvent.Failed,
                is OpenAiRealtimeTranscriptionEvent.Error,
                -> {
                    when (event) {
                        is OpenAiRealtimeTranscriptionEvent.Failed -> logger.warn(
                            "OpenAI 전사 실패: sessionId={}, itemId={}, eventId={}, code={}, message={}",
                            context.sessionId,
                            event.itemId,
                            event.eventId,
                            event.code,
                            event.message,
                        )

                        is OpenAiRealtimeTranscriptionEvent.Error -> logger.warn(
                            "OpenAI 오류: sessionId={}, eventId={}, code={}, message={}",
                            context.sessionId,
                            event.eventId,
                            event.code,
                            event.message,
                        )
                    }
                    failLocked(
                        context,
                        TranscriptionSessionEndReason.OPENAI_ERROR,
                        TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                        "실시간 전사 처리에 실패했습니다.",
                    )
                }

                is OpenAiRealtimeTranscriptionEvent.Closed -> {
                    logger.info(
                        "OpenAI 연결 종료 event: sessionId={}, statusCode={}, reason={}",
                        context.sessionId,
                        event.statusCode,
                        event.reason,
                    )
                    if (event.statusCode != 1000) {
                        failLocked(
                            context,
                            TranscriptionSessionEndReason.OPENAI_ERROR,
                            TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                            "실시간 전사 처리에 실패했습니다.",
                        )
                    }
                }
            }
        }
    }

    private fun bindCommittedAudio(context: RuntimeContext, itemId: String) {
        if (context.utterancesByItemId.containsKey(itemId)) return
        val boundary = context.pendingCommits.removeFirstOrNull()
        if (boundary == null) {
            failLocked(
                context,
                TranscriptionSessionEndReason.OPENAI_ERROR,
                TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                "실시간 전사 처리에 실패했습니다.",
            )
            return
        }
        context.utterancesByItemId[itemId] = Utterance(
            utteranceId = TSID.Factory.getTsid().toString(),
            boundary = boundary,
        )
    }

    private fun appendDelta(context: RuntimeContext, event: OpenAiRealtimeTranscriptionEvent.Delta) {
        val utterance = context.utterancesByItemId[event.itemId] ?: return
        if (utterance.completed) return
        utterance.partial.append(event.delta)
        if (!context.firstPartialRecorded) {
            context.firstPartialRecorded = true
            logger.info(
                "OpenAI 최초 partial 수신: sessionId={}, sequence={}, elapsedMs={}",
                context.sessionId,
                utterance.boundary.sequence,
                context.elapsed().toMillis(),
            )
            metrics.firstPartial(context.elapsed())
        }
        emit(
            context,
            TranscriptionStreamEvent.Partial(utterance.utteranceId, utterance.partial.toString()),
        )
    }

    private fun completeUtterance(context: RuntimeContext, event: OpenAiRealtimeTranscriptionEvent.Completed) {
        val utterance = context.utterancesByItemId[event.itemId] ?: return
        if (utterance.completed) return
        utterance.completed = true
        val text = event.transcript.trim()
        if (text.isEmpty()) {
            context.completedWithoutFinal += utterance.boundary.sequence
            metrics.transcriptEmpty()
            emitReadyFinals(context)
            signalIfDrained(context)
            return
        }
        val result = try {
            persistTranscriptSegmentHandler(
                PersistTranscriptSegmentCommand(
                    sessionId = context.sessionId,
                    sequence = utterance.boundary.sequence,
                    text = text,
                    startedAtMs = utterance.boundary.startedAtMs,
                    endedAtMs = utterance.boundary.endedAtMs,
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
        context.finalsBySequence[result.sequence] = TranscriptionStreamEvent.Final(
            segmentId = result.segmentId,
            utteranceId = utterance.utteranceId,
            sequence = result.sequence,
            text = result.text,
            startedAtMs = result.startedAtMs,
            endedAtMs = result.endedAtMs,
        )
        metrics.completedLatency(context.elapsed())
        emitReadyFinals(context)
        signalIfDrained(context)
    }

    private fun emitReadyFinals(context: RuntimeContext) {
        while (true) {
            val final = context.finalsBySequence.remove(context.nextEmitSequence)
            if (final != null) {
                context.nextEmitSequence += 1
                emit(context, final)
                continue
            }
            if (context.completedWithoutFinal.remove(context.nextEmitSequence)) {
                context.nextEmitSequence += 1
                continue
            }
            return
        }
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

    private val maxCommitBytes: Int
        get() = Math.toIntExact(properties.openai.maxCommitAudioDuration.toMillis() * PCM_BYTES_PER_MILLISECOND)

    private data class CommitBoundary(val sequence: Long, val startedAtMs: Long, val endedAtMs: Long)

    private data class Utterance(
        val utteranceId: String,
        val boundary: CommitBoundary,
        val partial: StringBuilder = StringBuilder(),
        var completed: Boolean = false,
    )

    private class RuntimeContext(val sessionId: String, val emit: (TranscriptionStreamEvent) -> Unit) {
        val lock = ReentrantLock()
        val drained = lock.newCondition()
        val pendingCommits = ArrayDeque<CommitBoundary>()
        val utterancesByItemId = mutableMapOf<String, Utterance>()
        val finalsBySequence = sortedMapOf<Long, TranscriptionStreamEvent.Final>()
        val completedWithoutFinal = mutableSetOf<Long>()
        val createdAtNanos = System.nanoTime()
        var activatedAtNanos = createdAtNanos
        var totalAudioBytes = 0L
        var uncommittedAudioBytes = 0
        var nextSequence = 1L
        var nextEmitSequence = 1L
        var closing = false
        var terminal = false
        var firstPartialRecorded = false
        var connection: OpenAiRealtimeTranscriptionConnection? = null

        fun isDrained(): Boolean = pendingCommits.isEmpty() && utterancesByItemId.values.all { it.completed }

        fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - activatedAtNanos)
    }

    companion object {
        private const val PCM_SAMPLE_BYTES = 2
        private const val PCM_BYTES_PER_MILLISECOND = 48L
        private val logger = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    }
}
