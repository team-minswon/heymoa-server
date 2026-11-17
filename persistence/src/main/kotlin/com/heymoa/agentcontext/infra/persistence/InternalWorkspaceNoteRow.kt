package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class InternalWorkspaceNoteRow @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val createdAt: Instant,
    val hasAnalysis: Boolean,
) {
    fun toProjection(): InternalWorkspaceNoteProjection =
        InternalWorkspaceNoteProjection(noteId, title, meetingStatus, createdAt, hasAnalysis)
}
