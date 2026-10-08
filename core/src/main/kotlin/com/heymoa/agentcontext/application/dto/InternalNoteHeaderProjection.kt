package com.heymoa.agentcontext.application.dto

import com.heymoa.note.domain.MeetingStatus

data class InternalNoteHeaderProjection(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val projectId: String,
)
