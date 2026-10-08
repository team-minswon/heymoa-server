package com.heymoa.agentcontext.application.dto

import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class InternalWorkspaceNoteProjection(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val createdAt: Instant,
    val hasAnalysis: Boolean,
)
