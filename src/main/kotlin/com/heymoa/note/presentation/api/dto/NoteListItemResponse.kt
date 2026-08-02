package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class NoteListItemResponse(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val lastRecordedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val meetingStartedBy: MeetingStartedByResponse?,
    val participants: List<NoteParticipantResponse>,
) {
    companion object {
        fun from(projection: NoteListProjection): NoteListItemResponse = NoteListItemResponse(
            projection.noteId,
            projection.projectId,
            projection.title,
            projection.createdAt,
            projection.updatedAt,
            projection.meetingStatus,
            projection.meetingStartedAt,
            projection.lastRecordedAt,
            projection.recordedDurationMs,
            projection.activeSessionStartedAt,
            projection.meetingStartedBy?.let { MeetingStartedByResponse.from(it) },
            projection.participants.map(NoteParticipantResponse::from),
        )
    }
}
