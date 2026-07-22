package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteProjection @QueryProjection constructor(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedById: String?,
    val meetingStartedByName: String?,
)
