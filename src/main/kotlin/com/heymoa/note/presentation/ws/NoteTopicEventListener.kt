package com.heymoa.note.presentation.ws

import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisFlowResponse
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.proposal.presentation.api.dto.ProposalRevisionResponse
import com.heymoa.proposal.presentation.api.dto.TranscriptAnalysisRunRangeResponse
import com.heymoa.proposal.presentation.api.dto.formatContextTimestamp
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.event.NoteTopicEvent
import com.heymoa.shared.application.event.ProposalChangedEvent
import com.heymoa.shared.application.event.RelationChangedEvent
import com.heymoa.shared.application.event.TranscriptAnalysisRunAppliedEvent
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
                        "노트 명제 이벤트 발행 실패: noteId={}, type={}, proposalId={}, revision={}, exception={}",
                        event.noteId,
                        "proposal.changed",
                        event.proposal.proposalId,
                        event.proposal.revision,
                        it.javaClass.simpleName,
                    )

                is TranscriptAnalysisRunAppliedEvent ->
                    log.warn(
                        "노트 명제 이벤트 발행 실패: noteId={}, type={}, runId={}, exception={}",
                        event.noteId,
                        "transcript-analysis-run.applied",
                        event.range.runId,
                        it.javaClass.simpleName,
                    )

                else -> log.warn(
                    "노트 토픽 이벤트 발행 실패: noteId={}, event={}, exception={}",
                    event.noteId,
                    event.javaClass.simpleName,
                    it.javaClass.simpleName,
                )
            }
        }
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

        is MeetingAnalysisChangedEvent -> NoteTopicMessage.MeetingAnalysisChanged(
            occurredAt = formatContextTimestamp(event.occurredAt),
            status = event.flow.status,
            regions = event.flow.regions.map { MeetingAnalysisFlowResponse.RegionResponse(it.region, it.state) },
        )

        is RelationChangedEvent -> NoteTopicMessage.RelationChanged(
            occurredAt = formatContextTimestamp(event.occurredAt),
            relations = event.relations.map {
                NoteTopicMessage.RelationChanged.Relation(
                    it.key.sourceProposalId,
                    it.key.targetProposalId,
                    it.key.kind,
                    it.open,
                )
            },
        )

        else -> error("지원하지 않는 노트 토픽 이벤트입니다: ${event.javaClass.simpleName}")
    }
}
