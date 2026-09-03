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
    data class TranscriptLine(val text: String, val startMs: Long)

    /** `meeting_items`를 kind별로 렌더한 markdown. 항목이 없는 섹션은 빈 문자열이다. */
    data class AnalysisSummary(val overview: String, val actionItems: String, val decisions: String)
}
