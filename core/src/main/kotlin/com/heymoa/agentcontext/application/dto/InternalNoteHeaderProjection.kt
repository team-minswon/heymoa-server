package com.heymoa.agentcontext.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection

data class InternalNoteHeaderProjection @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val projectId: String,
)
