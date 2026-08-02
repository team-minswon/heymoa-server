package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import java.time.Instant

data class NoteResult(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteUserInfo>,
) {
    companion object {
        fun from(
            note: Note,
            meetingStartedBy: NoteUserInfo?,
            timingSnapshot: NoteTimingSnapshot,
            participants: List<NoteUserInfo>,
        ): NoteResult = NoteResult(
            noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." },
            projectId = note.projectId,
            title = note.title,
            createdAt = note.createdAt,
            updatedAt = note.updatedAt,
            meetingStatus = note.meetingStatus,
            meetingStartedAt = timingSnapshot.meetingStartedAt,
            recordedDurationMs = timingSnapshot.recordedDurationMs,
            activeSessionStartedAt = timingSnapshot.activeSessionStartedAt,
            meetingStartedBy = meetingStartedBy,
            participants = participants,
        )
    }
}
