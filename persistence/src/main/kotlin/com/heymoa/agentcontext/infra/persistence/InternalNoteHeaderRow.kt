package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalNoteHeaderProjection
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection

data class InternalNoteHeaderRow @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val projectId: String,
) {
    fun toProjection(): InternalNoteHeaderProjection =
        InternalNoteHeaderProjection(noteId, title, meetingStatus, projectId)
}
