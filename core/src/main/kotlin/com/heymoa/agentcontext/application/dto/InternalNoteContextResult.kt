package com.heymoa.agentcontext.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.proposal.application.dto.AnalysisCandidateLedger

data class InternalNoteContextResult(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val transcript: List<TranscriptLine>,
    val analysis: AnalysisSummary?,
    val candidateLedger: AnalysisCandidateLedger? = null,
) {
    /** [speakerAssigned] 는 [speaker] 가 참여자 지정으로 풀린 이름이면 참이고, 「화자 X」 라벨이나 null 이면 거짓입니다. */
    data class TranscriptLine(
        val text: String,
        val startMs: Long,
        val speaker: String? = null,
        val speakerAssigned: Boolean = false,
    )

    /**
     * kind별로 렌더한 markdown. 항목이 없는 섹션은 빈 문자열이다. 구형 노트는 `meeting_items`, 새 흐름 노트는 검토본에서 온다.
     * [pendingApproval] 은 확정 전 검토본에서 온 요약이면 참이다 — 프로젝트 지식이 아닌 승인 전 내용이다.
     */
    data class AnalysisSummary(
        val overview: String,
        val actionItems: String,
        val decisions: String,
        val pendingApproval: Boolean = false,
    )
}
