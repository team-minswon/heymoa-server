package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.ProjectView
import java.time.Instant

data class NoteResult(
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
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteParticipantInfo>,
    val contextTopic: String? = null,
    val contextBackground: String? = null,
    val pausedAt: Instant? = null,
    val autoEnd: NoteAutoEndInfo? = null,
) {
    companion object {
        fun from(
            note: Note,
            project: ProjectView,
            meetingStartedBy: NoteUserInfo?,
            timingSnapshot: NoteTimingSnapshot,
            participants: List<NoteParticipantInfo>,
            autoEnd: NoteAutoEndInfo? = null,
        ): NoteResult = NoteResult(
            noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." },
            projectId = note.projectId,
            workspaceId = project.workspaceId,
            projectName = project.name,
            title = note.title,
            createdAt = requireNotNull(note.createdAt) { "저장된 노트의 생성 시각이 없습니다." },
            updatedAt = requireNotNull(note.updatedAt) { "저장된 노트의 수정 시각이 없습니다." },
            meetingStatus = note.meetingStatus,
            meetingStartedAt = note.displayStartedAt ?: timingSnapshot.meetingStartedAt,
            meetingEndedAt = note.displayEndedAt,
            recordedDurationMs = timingSnapshot.recordedDurationMs,
            activeSessionStartedAt = timingSnapshot.activeSessionStartedAt,
            pausedAt = timingSnapshot.lastRecordedEndedAt.takeIf { note.meetingStatus == MeetingStatus.PAUSED },
            meetingStartedBy = meetingStartedBy,
            participants = participants,
            contextTopic = note.contextTopic,
            contextBackground = note.contextBackground,
            autoEnd = autoEnd,
        )
    }
}

data class NoteAutoEndInfo(
    val scheduledAt: Instant? = null,
    val endedBy: MeetingEndedBy? = null,
    val reason: MeetingEndReason? = null,
    val pausedAt: Instant? = null,
    val pausedBusinessDays: Int? = null,
)
