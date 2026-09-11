package com.heymoa.analysis.application.dto

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.proposal.application.dto.ProposalRevisionProjection
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import java.time.Instant

/** 같은 DB 스냅샷의 저장 사실입니다. AI의 준비 판단이나 입력 해시를 담지 않습니다. */
data class MeetingAnalysisSource(
    val noteId: String,
    val projectId: String,
    val workspaceId: String,
    /** 같은 읽기의 프로젝트 판. AI 가 자기 지식 색인 판과 비교해 다시 읽을지 정한다. */
    val approvalVersion: Long,
    val meetingStatus: MeetingStatus,
    val meetingEndedAt: Instant?,
    val contents: Contents,
) {
    data class Contents(
        val utterances: List<TranscriptSegmentProjection>,
        val proposals: List<ProposalRevisionProjection>,
        val runs: List<Run>,
        val diarization: Diarization?,
        val labelAssignments: List<LabelAssignment>,
        val segmentAssignments: List<SegmentAssignment>,
        val participants: List<Participant>,
    ) {
        /** 종결 순서의 저장 출처 유무입니다. 미종결 실행과 준비 여부는 판단하지 않습니다. */
        val applyOrderKnown: Boolean
            get() = runs.all { it.completedAt == null || it.completionOrder != null }
    }

    data class Run(
        val runId: String,
        val fromSequence: Long,
        val toSequence: Long,
        val status: TranscriptAnalysisRunStatus,
        val completionOrder: Long?,
        val completedAt: Instant?,
        val rejectionReason: String?,
        val dropReasons: List<String>,
    )

    data class Diarization(
        val jobId: String,
        val stage: DiarizationStage,
        val outcome: DiarizationOutcome?,
        val speakerSourceSegmentIds: List<String>?,
    )

    data class LabelAssignment(val label: String, val participantId: String?, val editedByUserId: String)
    data class SegmentAssignment(val segmentId: String, val participantId: String, val editedByUserId: String)

    /** 그 회의의 참여 행. 주인은 계정([userId])과 임시 참여자([guestId]) 중 하나다. */
    data class Participant(val participantId: String, val name: String, val userId: String?, val guestId: String?)
}
