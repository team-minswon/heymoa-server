package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.dto.ProposalChangedEvent
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunAppliedEvent
import com.heymoa.contextclassification.presentation.api.dto.ProposalRevisionResponse
import com.heymoa.contextclassification.presentation.api.dto.TranscriptAnalysisRunRangeResponse
import com.heymoa.contextclassification.presentation.api.dto.formatContextTimestamp
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class NoteTopicEventListener(private val relay: NoteTopicRelay, private val mapper: NoteTopicMessageMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun publish(event: NoteTopicEvent) {
        val message = mapper.from(event)
        runCatching {
            relay.publish(event.noteId, message)
        }.onFailure {
            when (event) {
                is ProposalChangedEvent ->
                    log.warn(
                        "노트 명제 event 발행 실패: noteId={}, type={}, eventId={}, errorType={}",
                        event.noteId,
                        "proposal.changed",
                        event.eventId,
                        it.javaClass.simpleName,
                    )

                is TranscriptAnalysisRunAppliedEvent ->
                    log.warn(
                        "노트 명제 event 발행 실패: noteId={}, type={}, eventId={}, errorType={}",
                        event.noteId,
                        "transcript-analysis-run.applied",
                        event.eventId,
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
}

@Component
class NoteTopicMessageMapper(private val objectMapper: ObjectMapper) {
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

        is NoteMeetingStartedEvent -> NoteTopicMessage.MeetingStarted()

        is NoteMeetingEndedEvent -> NoteTopicMessage.MeetingEnded()

        is NoteRecordingStartedEvent -> NoteTopicMessage.RecordingStarted(
            transcriptionSessionId = event.transcriptionSessionId,
        )

        is NoteRecordingStoppedEvent -> NoteTopicMessage.RecordingStopped(
            transcriptionSessionId = event.transcriptionSessionId,
        )

        is ProposalChangedEvent -> NoteTopicMessage.ProposalChanged(
            eventId = event.eventId,
            changeOrdinal = event.changeOrdinal,
            occurredAt = formatContextTimestamp(event.occurredAt),
            proposal = ProposalRevisionResponse.from(event.proposal),
        )

        is TranscriptAnalysisRunAppliedEvent -> {
            val range = TranscriptAnalysisRunRangeResponse.from(event.range)
            check(range.appliedAt == formatContextTimestamp(event.occurredAt)) {
                "batch event occurredAt과 적용 범위 appliedAt이 다릅니다."
            }
            NoteTopicMessage.TranscriptAnalysisRunApplied(
                eventId = event.eventId,
                occurredAt = range.appliedAt,
                range = range,
            )
        }

        else -> error("지원하지 않는 노트 토픽 이벤트입니다: ${event.javaClass.simpleName}")
    }
}
