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
    data class TranscriptLine(
        val text: String,
        val startMs: Long,
        val speaker: String? = null,
        val speakerAssigned: Boolean = false,
    )

    data class AnalysisSummary(
        val overview: String,
        val actionItems: String,
        val decisions: String,
        val pendingApproval: Boolean = false,
    )
}
