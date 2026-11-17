package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.application.event.NoteTopicEvent
import com.heymoa.shared.domain.BaseException
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.domain.UtteranceAccumulator
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class UtteranceWriter(
    private val sessionId: String,
    private val noteId: String,
    private val lock: ReentrantLock,
    private val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    private val metrics: TranscriptionMetrics,
    private val traffic: Traffic,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    private val emit: (TranscriptionStreamEvent) -> Boolean,
    private val showsPartial: () -> Boolean,
    private val finalLatency: (endedAtMs: Long) -> Duration?,
    private val onQueued: () -> Unit,
    maxUtteranceLength: Duration = Duration.ZERO,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)

    private val accumulator = UtteranceAccumulator(maxUtteranceLength.toMillis())
    private var activeUtteranceId: String = TSID.Factory.getTsid().toString()
    private val pendingUtterances = ArrayDeque<PendingUtterance>()
    private var emittedTail = ""
    private var discarded = false

    private var lastAxis: (Long) -> Long = SAME_AXIS

    var persistedSegmentCount = 0L
        private set

    var lastEmittedEndMs: Long? = null
        private set

    fun accept(tokens: List<TranscriptToken>, axis: (Long) -> Long) {
        if (discarded) return
        lastAxis = axis
        val result = accumulator.accept(tokens, axis)
        if (result.discardedPartials > 0) {
            log.error(
                "확정 전에 발화가 끝나 화면의 말을 버립니다: sessionId={}, discardedTokens={}",
                sessionId,
                result.discardedPartials,
            )
        }
        metrics.droppedText(TranscriptionMetrics.DroppedText.DISCARDED_PARTIAL, result.discardedPartialMs, traffic)
        result.completed.forEach(::persist)
        emitPartial(result.confirmedText, result.pendingText)
    }

    fun drain(axis: (Long) -> Long = lastAxis) {
        if (discarded) return
        accumulator.drain(axis)?.let(::persist)
    }

    fun cutBeforeLastWord(notBeforeMs: Long): Long? {
        if (discarded) return null
        val (utterance, cutMs) = accumulator.cutBeforeLastWord(lastAxis, notBeforeMs)
        utterance?.let(::persist)
        return cutMs
    }

    fun unconfirmedFromMs(): Long? = accumulator.unconfirmedFromMs(lastAxis)

    fun tail(): String = lock.withLock { emittedTail }

    fun flushPending() {
        lock.withLock {
            while (true) {
                val head = pendingUtterances.firstOrNull() ?: return
                if (!save(head)) return
                pendingUtterances.removeFirst()
            }
        }
    }

    fun pendingCount(): Int = lock.withLock { pendingUtterances.size }

    fun discard() = lock.withLock {
        discarded = true
        pendingUtterances.clear()
        emittedTail = ""
    }

    fun emitPartial(confirmedText: String, pendingText: String) {
        if (discarded) return
        if (!showsPartial()) return
        if (confirmedText.isBlank() && pendingText.isBlank()) return
        publishTopicEvent(
            NoteTranscriptPartialEvent(
                noteId = noteId,
                transcriptionSessionId = sessionId,
                utteranceId = activeUtteranceId,
                confirmedText = confirmedText,
                pendingText = pendingText,
            ),
        )
        emit(TranscriptionStreamEvent.Partial(activeUtteranceId, confirmedText, pendingText))
    }

    private fun persist(utterance: UtteranceAccumulator.Utterance) {
        if (discarded) return
        emittedTail = "$emittedTail ${utterance.text}".takeLast(TAIL_CHARS)
        lastEmittedEndMs = utterance.endedAtMs
        val pending = PendingUtterance(activeUtteranceId, utterance, clock.instant())
        activeUtteranceId = TSID.Factory.getTsid().toString()
        if (pendingUtterances.isEmpty() && save(pending)) return
        if (pendingUtterances.size >= MAX_PENDING_UTTERANCES) {
            val dropped = pendingUtterances.removeFirst().utterance
            metrics.droppedText(
                TranscriptionMetrics.DroppedText.QUEUE_OVERFLOW,
                dropped.endedAtMs - dropped.startedAtMs,
                traffic,
            )
            log.error("DB 에 닿지 못한 발화가 상한을 넘어 가장 오래된 것을 버립니다: sessionId={}", sessionId)
        }
        pendingUtterances.addLast(pending)
        onQueued()
    }

    private fun save(pending: PendingUtterance): Boolean {
        val utterance = pending.utterance
        val result = try {
            persistTranscriptSegmentHandler(
                PersistTranscriptSegmentCommand(sessionId, utterance, pending.receivedAt),
            ) ?: return true
        } catch (exception: BaseException) {
            log.warn(
                "발화 저장 거절: sessionId={}, exception={}",
                sessionId,
                exception.javaClass.simpleName,
            )
            return true
        } catch (exception: Exception) {
            metrics.transcriptFailed()
            log.warn(
                "발화 저장 실패: sessionId={}, exception={}",
                sessionId,
                exception.javaClass.simpleName,
            )
            return false
        }
        persistedSegmentCount++
        if (!utterance.cutByLength) finalLatency(result.endedAtMs)?.let(metrics::finalLatency)
        publishTopicEvent(
            NoteTranscriptFinalEvent(
                noteId = noteId,
                transcriptionSessionId = sessionId,
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
            ),
        )
        emit(
            TranscriptionStreamEvent.Final(
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
                speakerLabel = null,
            ),
        )
        return true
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

    private class PendingUtterance(
        val utteranceId: String,
        val utterance: UtteranceAccumulator.Utterance,
        val receivedAt: Instant,
    )

    private companion object {
        const val MAX_PENDING_UTTERANCES = 200

        const val TAIL_CHARS = 64
    }
}
