package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.PersistFinalTranscriptCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val persistFinalTranscriptHandler: PersistFinalTranscriptHandler,
    private val streamingSttClient: StreamingSttClient,
    private val audioArchive: AudioArchive,
) {
    private val contexts = ConcurrentHashMap<String, RuntimeContext>()

    fun connect(
        userId: String,
        sessionId: String,
        emit: (TranscriptionStreamEvent) -> Unit,
    ) {
        val context = RuntimeContext(sessionId, emit)
        if (contexts.putIfAbsent(sessionId, context) != null) {
            throw DuplicateTranscriptionConnectionException()
        }
        var activated = false
        try {
            val session = lifecycleHandler.activate(userId, sessionId)
            activated = true
            context.archiveSink = audioArchive.open(sessionId, session.audioFormat)
            context.sttConnection = streamingSttClient.open(sessionId, session.audioFormat) { event ->
                handleProviderEvent(context, event)
            }
            emit(TranscriptionStreamEvent.Connected(sessionId))
        } catch (e: Exception) {
            contexts.remove(sessionId, context)
            abortResources(context)
            if (activated) {
                lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)
            }
            throw e
        }
    }

    fun receiveAudio(sessionId: String, audio: ByteArray) {
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        context.lock.withLock {
            if (context.closing) return
            if (audio.isEmpty()) {
                fail(
                    context,
                    TranscriptionSessionEndReason.INTERNAL_ERROR,
                    TranscriptionStreamEvent.Code.INVALID_AUDIO,
                    "빈 오디오 frame입니다.",
                )
                return
            }
            try {
                requireNotNull(context.archiveSink).write(audio)
            } catch (e: Exception) {
                fail(
                    context,
                    TranscriptionSessionEndReason.AUDIO_ARCHIVE_FAILURE,
                    TranscriptionStreamEvent.Code.AUDIO_ARCHIVE_FAILED,
                    e.message ?: "오디오 보관에 실패했습니다.",
                )
                return
            }
            try {
                requireNotNull(context.sttConnection).send(audio)
            } catch (e: Exception) {
                fail(
                    context,
                    TranscriptionSessionEndReason.STT_FAILURE,
                    TranscriptionStreamEvent.Code.STT_STREAM_FAILED,
                    e.message ?: "STT stream 전송에 실패했습니다.",
                )
            }
        }
    }

    fun stop(sessionId: String) {
        val context = contexts[sessionId] ?: throw TranscriptionSessionNotActiveException()
        context.lock.withLock {
            if (context.closing) return
            context.closing = true
            try {
                requireNotNull(context.sttConnection).finish()
            } catch (e: Exception) {
                failAfterClosing(
                    context,
                    TranscriptionSessionEndReason.STT_FAILURE,
                    TranscriptionStreamEvent.Code.STT_STREAM_FAILED,
                    e.message ?: "STT stream 종료에 실패했습니다.",
                )
                return
            }
            if (contexts[sessionId] !== context) return
            try {
                requireNotNull(context.archiveSink).complete()
            } catch (e: Exception) {
                failAfterClosing(
                    context,
                    TranscriptionSessionEndReason.AUDIO_ARCHIVE_FAILURE,
                    TranscriptionStreamEvent.Code.AUDIO_ARCHIVE_FAILED,
                    e.message ?: "오디오 보관 완료에 실패했습니다.",
                )
                return
            }
            try {
                lifecycleHandler.complete(sessionId)
                context.emit(TranscriptionStreamEvent.Completed(sessionId))
            } catch (e: Exception) {
                failAfterClosing(
                    context,
                    TranscriptionSessionEndReason.INTERNAL_ERROR,
                    TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                    e.message ?: "전사 세션 완료에 실패했습니다.",
                )
                return
            }
            contexts.remove(sessionId, context)
        }
    }

    fun disconnect(sessionId: String) {
        val context = contexts.remove(sessionId) ?: return
        context.lock.withLock {
            if (context.closing) return
            context.closing = true
            abortResources(context)
            lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        }
    }

    private fun handleProviderEvent(context: RuntimeContext, event: StreamingSttEvent) {
        context.lock.withLock {
            if (context.closing && event !is StreamingSttEvent.Final) return
            when (event) {
                is StreamingSttEvent.Partial -> emitOrFail(
                    context,
                    TranscriptionStreamEvent.Partial(event.segmentKey, event.text),
                )

                is StreamingSttEvent.Final -> persistAndEmitFinal(context, event)
                is StreamingSttEvent.Failure -> fail(
                    context,
                    TranscriptionSessionEndReason.STT_FAILURE,
                    TranscriptionStreamEvent.Code.STT_STREAM_FAILED,
                    event.reason,
                )
            }
        }
    }

    private fun persistAndEmitFinal(context: RuntimeContext, event: StreamingSttEvent.Final) {
        val sequence = context.nextSequence
        val result = try {
            persistFinalTranscriptHandler(
                PersistFinalTranscriptCommand(
                    context.sessionId,
                    sequence,
                    event.text,
                    event.startedAtMs,
                    event.endedAtMs,
                ),
            )
        } catch (e: Exception) {
            fail(
                context,
                TranscriptionSessionEndReason.INTERNAL_ERROR,
                TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                e.message ?: "확정 전사 저장에 실패했습니다.",
            )
            return
        }
        context.nextSequence += 1
        emitOrFail(
            context,
            TranscriptionStreamEvent.Final(
                result.segmentId,
                event.segmentKey,
                result.sequence,
                result.text,
                result.startedAtMs,
                result.endedAtMs,
            ),
        )
    }

    private fun emitOrFail(context: RuntimeContext, event: TranscriptionStreamEvent) {
        try {
            context.emit(event)
        } catch (e: Exception) {
            fail(
                context,
                TranscriptionSessionEndReason.INTERNAL_ERROR,
                TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                e.message ?: "전사 event 전송에 실패했습니다.",
            )
        }
    }

    private fun fail(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        message: String,
    ) {
        context.lock.withLock {
            if (contexts[context.sessionId] !== context) return
            context.closing = true
            failAfterClosing(context, reason, code, message)
        }
    }

    private fun failAfterClosing(
        context: RuntimeContext,
        reason: TranscriptionSessionEndReason,
        code: TranscriptionStreamEvent.Code,
        message: String,
    ) {
        contexts.remove(context.sessionId, context)
        abortResources(context)
        runCatching { lifecycleHandler.interrupt(context.sessionId, reason) }
        runCatching { context.emit(TranscriptionStreamEvent.Error(code, message)) }
    }

    private fun abortResources(context: RuntimeContext) {
        runCatching { context.sttConnection?.abort() }
        runCatching { context.archiveSink?.abort() }
    }

    private class RuntimeContext(
        val sessionId: String,
        val emit: (TranscriptionStreamEvent) -> Unit,
    ) {
        val lock = ReentrantLock()
        var sttConnection: StreamingSttConnection? = null
        var archiveSink: AudioArchiveSink? = null
        var nextSequence = 1L
        var closing = false
    }
}
