package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class NoteListProjection(
    val noteId: String,
    val projectId: String,
    val projectName: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val lastRecordedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val pausedAt: Instant?,
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteParticipantInfo>,
)
