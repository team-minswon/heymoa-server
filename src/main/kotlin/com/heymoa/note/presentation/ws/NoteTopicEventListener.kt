package com.heymoa.note.presentation.ws

import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.proposal.application.dto.ProposalChangedEvent
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunAppliedEvent
import com.heymoa.proposal.presentation.api.dto.ProposalRevisionResponse
import com.heymoa.proposal.presentation.api.dto.TranscriptAnalysisRunRangeResponse
import com.heymoa.proposal.presentation.api.dto.formatContextTimestamp
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 발행은 [publisher] 에서 한다. 전사 partial·final 은 업체 이벤트를 받는 스레드가 녹음 잠금을 쥔 채 부르는데, Valkey 가 멎으면 그
 * 자리에서 명령 시한만큼 붙들려 같은 잠금을 쓰는 업체 전송이 밀린다(APP-743).
 *
 * ★ **발행 스레드는 하나다.** 같은 노트의 partial·final 은 녹음 잠금 아래에서 차례로 들어오므로 줄 하나를 한 스레드가 비우면 Valkey 에
 * 닿는 순서도 같다. 풀을 물리면 화면에서 글자가 뒤로 간다. 줄이 밀리면 partial 부터 버린다 — 다음 partial·final 이 덮는다. 팬아웃은
 * 원래 잃어도 되는 Pub/Sub 이다.
 */
@Component
class NoteTopicEventListener internal constructor(
    private val relay: NoteTopicRelay,
    private val mapper: NoteTopicMessageMapper,
    private val publisher: Executor,
) {
    @Autowired
    constructor(relay: NoteTopicRelay, mapper: NoteTopicMessageMapper) : this(relay, mapper, singlePublisher())

    private val log = LoggerFactory.getLogger(javaClass)
    private val dropped = AtomicLong()
    private val pending = AtomicInteger()

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun publish(event: NoteTopicEvent) {
        val message = mapper.from(event)
        if (event is NoteTranscriptPartialEvent && pending.get() >= PARTIAL_BACKLOG) return drop(event)
        pending.incrementAndGet()
        try {
            publisher.execute {
                try {
                    send(event, message)
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (_: RejectedExecutionException) {
            pending.decrementAndGet()
            drop(event)
        }
    }

    /** 내려가기 전에 받아 둔 발행을 [SHUTDOWN_WAIT] 까지 마저 보낸다. 커밋된 final·녹음 종료가 줄에 남은 채 사라지지 않게. */
    @PreDestroy
    fun close() {
        val service = publisher as? ExecutorService ?: return
        service.shutdown()
        if (!service.awaitTermination(SHUTDOWN_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("노트 토픽 발행을 다 못 보내고 내려갑니다: pending={}", pending.get())
        }
    }

    private fun drop(event: NoteTopicEvent) {
        // Valkey 가 멎으면 토큰마다 여기에 온다. 로그가 소음이 되지 않게 접는다
        val count = dropped.incrementAndGet()
        if (count % DROP_LOG_EVERY == 1L) {
            log.warn(
                "노트 토픽 발행이 밀려 버립니다: noteId={}, event={}, dropped={}",
                event.noteId,
                event.javaClass.simpleName,
                count,
            )
        }
    }

    private fun send(event: NoteTopicEvent, message: NoteTopicMessage) {
        runCatching {
            relay.publish(event.noteId, message)
        }.onFailure {
            when (event) {
                is ProposalChangedEvent ->
                    log.warn(
                        "노트 명제 event 발행 실패: noteId={}, type={}, proposalId={}, revision={}, errorType={}",
                        event.noteId,
                        "proposal.changed",
                        event.proposal.proposalId,
                        event.proposal.revision,
                        it.javaClass.simpleName,
                    )

                is TranscriptAnalysisRunAppliedEvent ->
                    log.warn(
                        "노트 명제 event 발행 실패: noteId={}, type={}, runId={}, errorType={}",
                        event.noteId,
                        "transcript-analysis-run.applied",
                        event.range.runId,
                        it.javaClass.simpleName,
                    )

                else -> log.warn(
                    "노트 토픽 발행 실패: noteId={}, event={}",
                    event.noteId,
                    event.javaClass.simpleName,
                    it,
                )
            }
        }
    }

    private companion object {
        const val PARTIAL_BACKLOG = 1_024
        const val QUEUE_CAPACITY = 8_192
        const val DROP_LOG_EVERY = 1_000L
        val SHUTDOWN_WAIT: Duration = Duration.ofSeconds(3)

        // ponytail: 한 스레드라 처리량이 Valkey 왕복 하나에 묶인다. 노트별 순서만 지키면 되므로 모자라면 noteId 로 나눈 단일 스레드 여럿
        fun singlePublisher(): ExecutorService = ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(QUEUE_CAPACITY),
            Thread.ofPlatform().name("note-topic-publish").daemon().factory(),
            ThreadPoolExecutor.AbortPolicy(),
        )
    }
}

@Component
class NoteTopicMessageMapper {
    fun from(event: NoteTopicEvent): NoteTopicMessage = when (event) {
        is NoteTranscriptPartialEvent -> NoteTopicMessage.TranscriptPartial(
            transcriptionSessionId = event.transcriptionSessionId,
            utteranceId = event.utteranceId,
            confirmedText = event.confirmedText,
            pendingText = event.pendingText,
        )

        is NoteTranscriptFinalEvent -> NoteTopicMessage.TranscriptFinal(
            transcriptionSessionId = event.transcriptionSessionId,
            segmentId = event.segmentId,
            utteranceId = event.utteranceId,
            sequence = event.sequence,
            text = event.text,
            startedAtMs = event.startedAtMs,
            endedAtMs = event.endedAtMs,
        )

        is NoteMeetingStartedEvent -> NoteTopicMessage.MeetingStarted(
            meetingStatus = event.meetingStatus,
            meetingStartedAt = event.meetingStartedAt,
            recordedDurationMs = event.recordedDurationMs,
            activeSessionStartedAt = event.activeSessionStartedAt,
        )

        is NoteMeetingEndedEvent -> NoteTopicMessage.MeetingEnded(
            meetingStatus = event.meetingStatus,
            meetingStartedAt = event.meetingStartedAt,
            recordedDurationMs = event.recordedDurationMs,
            activeSessionStartedAt = event.activeSessionStartedAt,
        )

        is NoteRecordingStartedEvent -> NoteTopicMessage.RecordingStarted(
            transcriptionSessionId = event.transcriptionSessionId,
            meetingStatus = event.meetingStatus,
            meetingStartedAt = event.meetingStartedAt,
            recordedDurationMs = event.recordedDurationMs,
            activeSessionStartedAt = event.activeSessionStartedAt,
        )

        is NoteRecordingStoppedEvent -> NoteTopicMessage.RecordingStopped(
            transcriptionSessionId = event.transcriptionSessionId,
            meetingStatus = event.meetingStatus,
            meetingStartedAt = event.meetingStartedAt,
            recordedDurationMs = event.recordedDurationMs,
            activeSessionStartedAt = event.activeSessionStartedAt,
        )

        is ProposalChangedEvent -> NoteTopicMessage.ProposalChanged(
            occurredAt = formatContextTimestamp(event.occurredAt),
            proposal = ProposalRevisionResponse.from(event.proposal),
        )

        is TranscriptAnalysisRunAppliedEvent -> {
            val range = TranscriptAnalysisRunRangeResponse.from(event.range)
            check(range.appliedAt == formatContextTimestamp(event.occurredAt)) {
                "batch event occurredAt과 적용 범위 appliedAt이 다릅니다."
            }
            NoteTopicMessage.TranscriptAnalysisRunApplied(
                occurredAt = range.appliedAt,
                range = range,
            )
        }

        else -> error("지원하지 않는 노트 토픽 이벤트입니다: ${event.javaClass.simpleName}")
    }
}
