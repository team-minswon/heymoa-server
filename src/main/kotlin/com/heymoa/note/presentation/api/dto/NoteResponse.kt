package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class NoteResponse(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val meetingStartedBy: MeetingStartedByResponse?,
    val participants: List<NoteParticipantResponse>,
) {
    companion object {
        fun from(result: NoteResult): NoteResponse = NoteResponse(
            result.noteId,
            result.projectId,
            result.title,
            result.createdAt,
            result.updatedAt,
            result.meetingStatus,
            result.meetingStartedAt,
            result.recordedDurationMs,
            result.activeSessionStartedAt,
            result.meetingStartedBy?.let { MeetingStartedByResponse.from(it) },
            result.participants.map(NoteParticipantResponse::from),
        )
    }
}
