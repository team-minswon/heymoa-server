package com.heymoa.agentcontext.application.dto

import com.heymoa.note.domain.MeetingStatus

data class InternalNoteContextResult(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val transcript: List<TranscriptLine>,
    val analysis: AnalysisSummary?,
) {
    data class TranscriptLine(val text: String, val startMs: Long)

    data class AnalysisSummary(val overview: String, val actionItems: String, val insights: String)
}
