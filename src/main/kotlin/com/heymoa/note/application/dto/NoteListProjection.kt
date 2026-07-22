package com.heymoa.note.application.dto

import java.time.Instant

data class NoteListProjection(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val lastRecordedAt: Instant?,
    val recordedDurationMs: Long,
    val meetingStartedBy: MeetingStartedBy?,
)
