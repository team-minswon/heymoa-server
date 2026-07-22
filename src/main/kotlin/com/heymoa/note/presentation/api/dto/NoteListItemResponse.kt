package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteListProjection
import java.time.Instant

data class NoteListItemResponse(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val lastRecordedAt: Instant?,
    val recordedDurationMs: Long,
    val meetingStartedBy: MeetingStartedByResponse?,
) {
    companion object {
        fun from(projection: NoteListProjection): NoteListItemResponse = NoteListItemResponse(
            projection.noteId,
            projection.projectId,
            projection.title,
            projection.createdAt,
            projection.updatedAt,
            projection.lastRecordedAt,
            projection.recordedDurationMs,
            projection.meetingStartedBy?.let { MeetingStartedByResponse.from(it) },
        )
    }
}
