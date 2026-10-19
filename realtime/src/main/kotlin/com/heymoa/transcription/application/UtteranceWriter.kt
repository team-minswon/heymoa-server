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

/**
 * 부착 하나의 토큰을 발화로 모아 저장하고 화면에 낸다. DB 에 못 닿은 발화는 줄에 두고 다시 저장한다.
 *
 * 상태는 전부 업체 갈래의 [lock](`branch.lock`) 이 지킨다. 토큰 콜백은 그 잠금 안에서 불리므로, [accept]·[drain]·[cutBeforeLastWord]·
 * [emitPartial] 을 부르는 쪽이 잠금을 쥔다. 줄 비우기·셈·끝 글자는 잠금을 스스로 잡는다. 저장이 잠금을 쥔 채 DB 를 부르므로
 * 그동안 같은 갈래의 전송도 기다린다.
 */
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
    /** 지금 화면에 확정 전 글자를 내도 되나. */
    private val showsPartial: () -> Boolean,
    private val finalLatency: (endedAtMs: Long) -> Duration?,
    /** 발화를 줄에 두었다. */
    private val onQueued: () -> Unit,
    /** 확정이 이만큼 쌓이면 발화 끝 표시가 없어도 쪼갠다. 0 이면 끈다. */
    maxUtteranceLength: Duration = Duration.ZERO,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)

    private val accumulator = UtteranceAccumulator(maxUtteranceLength.toMillis())
    private var activeUtteranceId: String = TSID.Factory.getTsid().toString()
    private val pendingUtterances = ArrayDeque<PendingUtterance>()
    private var emittedTail = ""
    private var discarded = false

    /** 마지막으로 받은 토큰의 시계. 확정 전인 말을 자르거나 털 때 같은 시계로 옮긴다. */
    private var lastAxis: (Long) -> Long = SAME_AXIS

    var persistedSegmentCount = 0L
        private set

    /** 마지막으로 낸 발화의 끝(회의 축). */
    var lastEmittedEndMs: Long? = null
        private set

    fun accept(tokens: List<TranscriptToken>, axis: (Long) -> Long) {
        if (discarded) return
        lastAxis = axis
        val result = accumulator.accept(tokens, axis)
        if (result.discardedPartials > 0) {
            // 되돌릴 수 없는 유실이라 ERROR 다. 평소에는 한 줄도 안 찍힌다
            log.error(
                "확정 전에 발화가 끝나 화면의 말을 버립니다: sessionId={}, discardedTokens={}",
                sessionId,
                result.discardedPartials,
            )
        }
        metrics.droppedText(TranscriptionMetrics.DroppedText.DISCARDED_PARTIAL, result.discardedPartialMs, traffic)
        result.completed.forEach(::persist)
        // 저장보다 뒤다. 표시 뒤에 남은 토큰은 다음 발화의 첫 글자라, final 앞에 보내면
        // 클라이언트가 final 을 받으며 지운다(heymoa-web `transcript-reducer`)
        emitPartial(result.confirmedText, result.pendingText)
    }

    /** `<end>` 없이 남은 확정 토큰을 발화로 낸다. */
    fun drain(axis: (Long) -> Long = lastAxis) {
        if (discarded) return
        accumulator.drain(axis)?.let(::persist)
    }

    /** 확정된 말의 마지막 어절 앞에서 자르고 그 앞을 낸다. 자른 자리, 확정된 말이 없으면 null. */
    fun cutBeforeLastWord(notBeforeMs: Long): Long? {
        if (discarded) return null
        val (utterance, cutMs) = accumulator.cutBeforeLastWord(lastAxis, notBeforeMs)
        utterance?.let(::persist)
        return cutMs
    }

    fun unconfirmedFromMs(): Long? = accumulator.unconfirmedFromMs(lastAxis)

    fun tail(): String = lock.withLock { emittedTail }

    /** 줄에 미뤄 둔 발화를 순서대로 저장한다. DB 에 또 못 닿으면 거기서 멈춘다. */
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

    /** 삭제된 회의의 대기 발화를 버리고 늦은 업체 콜백도 받지 않습니다. */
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
        // 발화가 끝났으니 다음 발화는 새 id 다. 클라이언트가 이 id 의 final 을 받아야 partial 을 지운다
        activeUtteranceId = TSID.Factory.getTsid().toString()
        // 순번이 저장할 때 매겨지므로 앞선 것이 줄에 있으면 뒤에 선다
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

    /** 저장했거나 다시 해도 소용없으면(세션이 발화를 안 받음) true. DB 에 못 닿았으면 false. */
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
        // 길이 상한으로 자른 행은 말이 끝난 자리가 아니라 우리가 자른 자리라 끝에서 저장까지가 부풀려진다. 지표에서 뺀다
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
                // 실시간에는 항상 비어 있다. 화자는 회의 뒤 화자 분리가 채운다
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

    /** [receivedAt] 은 업체에게서 받은 시각. 줄에서 늦게 저장해도 닫힌 세션의 유예를 이 시각으로 잰다. */
    private class PendingUtterance(
        val utteranceId: String,
        val utterance: UtteranceAccumulator.Utterance,
        val receivedAt: Instant,
    )

    private companion object {
        /** 발화 끝은 2.8~26초에 한 번이라 DB 없이 9~87분을 버틴다. */
        const val MAX_PENDING_UTTERANCES = 200

        /** 넘길 때 남기는 끝 글자. 이음매는 끝 12자만 본다. */
        const val TAIL_CHARS = 64
    }
}
