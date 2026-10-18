package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class NoteResponse(
    val noteId: String,
    val projectId: String,
    val workspaceId: String,
    val projectName: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val meetingEndedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val meetingStartedBy: NoteUserResponse?,
    val participants: List<NoteParticipantResponse>,
    val contextTopic: String?,
    val contextBackground: String?,
) {
    companion object {
        fun from(result: NoteResult): NoteResponse = NoteResponse(
            result.noteId,
            result.projectId,
            result.workspaceId,
            result.projectName,
            result.title,
            result.createdAt,
            result.updatedAt,
            result.meetingStatus,
            result.meetingStartedAt,
            result.meetingEndedAt,
            result.recordedDurationMs,
            result.activeSessionStartedAt,
            result.meetingStartedBy?.let { NoteUserResponse.from(it) },
            result.participants.map(NoteParticipantResponse::from),
            result.contextTopic,
            result.contextBackground,
        )
    }
}
