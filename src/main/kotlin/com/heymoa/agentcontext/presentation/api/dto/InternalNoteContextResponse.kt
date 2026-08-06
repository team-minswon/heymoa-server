package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.InternalNoteContextResult
import com.heymoa.note.domain.MeetingStatus

data class InternalNoteContextResponse(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val transcript: List<TranscriptLineResponse>,
    val analysis: AnalysisSummaryResponse?,
) {
    data class TranscriptLineResponse(val text: String, val startMs: Long)

    data class AnalysisSummaryResponse(val overview: String, val actionItems: String, val decisions: String)

    companion object {
        fun from(result: InternalNoteContextResult): InternalNoteContextResponse = InternalNoteContextResponse(
            noteId = result.noteId,
            title = result.title,
            meetingStatus = result.meetingStatus,
            transcript = result.transcript.map { TranscriptLineResponse(it.text, it.startMs) },
            analysis = result.analysis?.let { AnalysisSummaryResponse(it.overview, it.actionItems, it.decisions) },
        )
    }
}
