package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

/** 에이전트용 노트 상세. 공개 [NoteResponse] 와 달리 회의 시작자와 참여자의 `email` 이 없습니다. */
data class InternalNoteResponse(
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
    val meetingStartedBy: StartedBy?,
    val participants: List<Participant>,
) {
    data class StartedBy(val userId: String, val name: String, val image: String?)

    data class Participant(
        val participantId: String,
        val userId: String?,
        val guestId: String?,
        val name: String,
        val image: String?,
    ) {
        companion object {
            fun from(info: NoteParticipantInfo) =
                Participant(info.participantId, info.userId, info.guestId, info.name, info.image)
        }
    }

    companion object {
        fun from(result: NoteResult) = InternalNoteResponse(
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
            result.meetingStartedBy?.let { StartedBy(it.userId, it.name, it.image) },
            result.participants.map(Participant::from),
        )
    }
}
