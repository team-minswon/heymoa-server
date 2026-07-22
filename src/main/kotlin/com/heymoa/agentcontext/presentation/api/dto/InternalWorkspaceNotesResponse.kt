package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class InternalWorkspaceNotesResponse(val notes: List<InternalWorkspaceNoteResponse>) {
    data class InternalWorkspaceNoteResponse(
        val noteId: String,
        val title: String,
        val meetingStatus: MeetingStatus,
        val createdAt: Instant,
        val hasAnalysis: Boolean,
    )

    companion object {
        fun from(projections: List<InternalWorkspaceNoteProjection>): InternalWorkspaceNotesResponse =
            InternalWorkspaceNotesResponse(
                projections.map {
                    InternalWorkspaceNoteResponse(
                        noteId = it.noteId,
                        title = it.title,
                        meetingStatus = it.meetingStatus,
                        createdAt = it.createdAt,
                        hasAnalysis = it.hasAnalysis,
                    )
                },
            )
    }
}
