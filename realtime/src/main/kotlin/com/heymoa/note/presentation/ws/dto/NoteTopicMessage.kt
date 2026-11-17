package com.heymoa.note.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.dto.ProposalCitationProjection
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.shared.application.formatContextTimestamp
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalOperationKind
import com.heymoa.shared.domain.ProposalRevisionSource
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.domain.TranscriptAnalysisApplyStatus
import java.time.Instant

/** `EXISTING_PROPERTY` 라 이미 있는 `type` 을 그대로 써 브라우저 JSON 에 판별 필드가 따로 붙지 않습니다. */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.EXISTING_PROPERTY,
    property = "type",
    visible = true,
)
@JsonSubTypes(
    JsonSubTypes.Type(NoteTopicMessage.TranscriptPartial::class, name = "transcript.partial"),
    JsonSubTypes.Type(NoteTopicMessage.TranscriptFinal::class, name = "transcript.final"),
    JsonSubTypes.Type(NoteTopicMessage.MeetingStarted::class, name = "meeting.started"),
    JsonSubTypes.Type(NoteTopicMessage.MeetingEnded::class, name = "meeting.ended"),
    JsonSubTypes.Type(NoteTopicMessage.RecordingStarted::class, name = "recording.started"),
    JsonSubTypes.Type(NoteTopicMessage.RecordingStopped::class, name = "recording.stopped"),
    JsonSubTypes.Type(NoteTopicMessage.ProposalChanged::class, name = "proposal.changed"),
    JsonSubTypes.Type(NoteTopicMessage.TranscriptAnalysisRunApplied::class, name = "transcript-analysis-run.applied"),
    JsonSubTypes.Type(NoteTopicMessage.MeetingAnalysisChanged::class, name = "meeting-analysis.changed"),
    JsonSubTypes.Type(NoteTopicMessage.RelationChanged::class, name = "relation.changed"),
    JsonSubTypes.Type(NoteTopicMessage.AgendasChanged::class, name = "agendas.changed"),
)
sealed interface NoteTopicMessage {
    val type: String

    sealed interface MeetingStateMessage : NoteTopicMessage {
        val meetingStatus: MeetingStatus
        val meetingStartedAt: Instant?
        val recordedDurationMs: Long
        val activeSessionStartedAt: Instant?
    }

    data class TranscriptPartial(
        override val type: String = "transcript.partial",
        val transcriptionSessionId: String,
        val utteranceId: String,
        val confirmedText: String,
        val pendingText: String,
    ) : NoteTopicMessage

    data class TranscriptFinal(
        override val type: String = "transcript.final",
        val transcriptionSessionId: String,
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
    ) : NoteTopicMessage

    /** 새 필드에는 기본값을 둡니다. 롤링 배포 중 구 버전이 Valkey 로 보낸 JSON 을 신 버전이 읽으므로, 없으면 역직렬화가 실패합니다. */
    data class MeetingStarted(
        override val type: String = "meeting.started",
        override val meetingStatus: MeetingStatus = MeetingStatus.IN_PROGRESS,
        override val meetingStartedAt: Instant? = null,
        override val recordedDurationMs: Long = 0,
        override val activeSessionStartedAt: Instant? = null,
    ) : MeetingStateMessage

    data class MeetingEnded(
        override val type: String = "meeting.ended",
        override val meetingStatus: MeetingStatus = MeetingStatus.ENDED,
        override val meetingStartedAt: Instant? = null,
        override val recordedDurationMs: Long = 0,
        override val activeSessionStartedAt: Instant? = null,
    ) : MeetingStateMessage

    data class RecordingStarted(
        override val type: String = "recording.started",
        val transcriptionSessionId: String,
        override val meetingStatus: MeetingStatus = MeetingStatus.IN_PROGRESS,
        override val meetingStartedAt: Instant? = null,
        override val recordedDurationMs: Long = 0,
        override val activeSessionStartedAt: Instant? = null,
    ) : MeetingStateMessage

    data class RecordingStopped(
        override val type: String = "recording.stopped",
        val transcriptionSessionId: String,
        override val meetingStatus: MeetingStatus = MeetingStatus.PAUSED,
        override val meetingStartedAt: Instant? = null,
        override val recordedDurationMs: Long = 0,
        override val activeSessionStartedAt: Instant? = null,
    ) : MeetingStateMessage

    data class ProposalChanged(
        override val type: String = "proposal.changed",
        val occurredAt: String,
        val proposal: Proposal,
    ) : NoteTopicMessage {
        data class Proposal(
            val proposalId: String,
            val revision: Long,
            val operation: ProposalOperationKind,
            val revisionSource: ProposalRevisionSource,
            val kind: ProposalKind,
            val status: ProposalStatus,
            val closeReason: ProposalCloseReason?,
            val content: String,
            val createdSequence: Long,
            val lastEvidenceSequence: Long,
            val aiSemanticRevisionCount: Int,
            val resolvesProposalId: String?,
            val citations: List<Citation>,
        ) {
            data class Citation(
                val segmentId: String,
                val sequence: Long,
                val startedAtMs: Long,
                val endedAtMs: Long,
                val text: String,
                val role: CitationRole,
            )

            companion object {
                fun from(projection: ProposalRevisionProjection) = Proposal(
                    proposalId = projection.proposalId,
                    revision = projection.revision,
                    operation = projection.operation,
                    revisionSource = projection.revisionSource,
                    kind = projection.kind,
                    status = projection.status,
                    closeReason = projection.closeReason,
                    content = projection.content,
                    createdSequence = projection.originSequence,
                    lastEvidenceSequence = projection.lastCitedSequence,
                    aiSemanticRevisionCount = projection.aiSemanticRevisionCount,
                    resolvesProposalId = projection.resolvesProposalId,
                    citations = projection.citations.map(::citation),
                )

                private fun citation(projection: ProposalCitationProjection) = Citation(
                    segmentId = projection.segmentId,
                    sequence = projection.sequence,
                    startedAtMs = projection.startedAtMs,
                    endedAtMs = projection.endedAtMs,
                    text = projection.text,
                    role = projection.role,
                )
            }
        }
    }

    data class TranscriptAnalysisRunApplied(
        override val type: String = "transcript-analysis-run.applied",
        val occurredAt: String,
        val range: Range,
    ) : NoteTopicMessage {
        data class Range(
            val runId: String,
            val applyStatus: TranscriptAnalysisApplyStatus,
            val fromSequence: Long,
            val toSequence: Long,
            val fromStartedAtMs: Long,
            val toEndedAtMs: Long,
            val rawDeltaSaturated: Boolean,
            val semanticUnitSaturated: Boolean,
            val appliedAt: String,
        ) {
            companion object {
                fun from(projection: TranscriptAnalysisRunRangeProjection) = Range(
                    runId = projection.runId,
                    applyStatus = TranscriptAnalysisApplyStatus.from(projection.applyStatus),
                    fromSequence = projection.fromSequence,
                    toSequence = projection.toSequence,
                    fromStartedAtMs = projection.fromStartedAtMs,
                    toEndedAtMs = projection.toEndedAtMs,
                    rawDeltaSaturated = projection.rawDeltaSaturated,
                    semanticUnitSaturated = projection.semanticUnitSaturated,
                    appliedAt = formatContextTimestamp(projection.appliedAt),
                )
            }
        }
    }

    data class MeetingAnalysisChanged(
        override val type: String = "meeting-analysis.changed",
        val occurredAt: String,
        val status: MeetingAnalysisFlowStatus,
        val regions: List<Region>,
    ) : NoteTopicMessage {
        data class Region(val region: MeetingAnalysisRegion, val status: MeetingAnalysisRegionState) {
            companion object {
                fun from(region: MeetingAnalysisFlow.Region) = Region(region.region, region.state)
            }
        }
    }

    data class RelationChanged(
        override val type: String = "relation.changed",
        val occurredAt: String,
        val relations: List<Relation>,
    ) : NoteTopicMessage {
        data class Relation(
            val sourceProposalId: String,
            val targetProposalId: String,
            val kind: String,
            val open: Boolean,
        )
    }

    data class AgendasChanged(override val type: String = "agendas.changed", val occurredAt: String) : NoteTopicMessage
}
