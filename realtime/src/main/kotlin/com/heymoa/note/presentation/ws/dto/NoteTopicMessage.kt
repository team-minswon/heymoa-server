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

/**
 * 이 타입은 Valkey 채널을 지나므로 역직렬화도 된다. `EXISTING_PROPERTY` 라 이미 있는 `type` 을
 * 그대로 쓴다 — 브라우저가 받는 JSON 에 판별 필드가 따로 붙지 않는다.
 */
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

    /** 회의 상태를 싣는 프레임 넷. 화면이 이 넷만으로 헤더의 상태와 시계를 세운다. */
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

    /**
     * 회의 생애 프레임이 바뀐 상태를 같이 싣는다. 「무언가 바뀌었다」만 말하면 노트를 연 멤버
     * 전원이 그 신호를 REST 왕복으로 번역한다.
     *
     * 새 필드에는 기본값이 있다. 이 타입은 Valkey 채널을 지나 다른 인스턴스가 되읽는데,
     * 롤링 배포 중에는 구 버전이 실어 보낸 JSON 을 신 버전이 읽는 창이 반드시 생긴다. 기본값이
     * 없으면 그 창에서 배달이 통째로 실패한다 — `NoteTopicSubscriber` 가 warn 한 줄만 남기고
     * 그 노트의 실시간이 조용히 멈춘다.
     */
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
        /** REST 의 명제 개정 응답과 같은 와이어 형태입니다. 이 메시지가 따로 들고 있어 api 패키지를 모릅니다. */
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
        /** REST 의 전사 분석 적용 구간 응답과 같은 와이어 형태입니다. */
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

    /** 회의 뒤 분석의 흐름이나 영역 진행이 바뀌었습니다. 결과 본문은 없으며, 화면은 받으면 필요한 조회를 부릅니다. */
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

    /**
     * 회의 안 관계가 열리거나 닫혔습니다. 바뀐 관계 키와 열림 여부만 싣고, 화면은 받으면
     * `GET /v1/notes/{noteId}/relations` 를 다시 읽습니다.
     */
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

    /** 노트의 안건 목록이 바뀌었다는 신호. 화면은 받으면 안건을 다시 읽는다. */
    data class AgendasChanged(override val type: String = "agendas.changed", val occurredAt: String) : NoteTopicMessage
}
