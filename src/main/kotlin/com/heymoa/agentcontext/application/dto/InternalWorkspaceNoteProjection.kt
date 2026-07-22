package com.heymoa.agentcontext.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class InternalWorkspaceNoteProjection @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val createdAt: Instant,
    val hasAnalysis: Boolean,
)
