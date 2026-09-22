package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.project.domain.Project
import java.time.Instant

data class NoteResult(
    val noteId: String,
    val projectId: String,
    /**
     * 노트만 받은 화면이 워크스페이스를 알려고 프로젝트를 한 번 더 조회하고 있었다.
     * 접근 검증이 이미 그 행을 읽으므로 조회가 늘지 않는다.
     */
    val workspaceId: String,
    val projectName: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteParticipantInfo>,
) {
    companion object {
        fun from(
            note: Note,
            project: Project,
            meetingStartedBy: NoteUserInfo?,
            timingSnapshot: NoteTimingSnapshot,
            participants: List<NoteParticipantInfo>,
        ): NoteResult = NoteResult(
            noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." },
            projectId = note.projectId,
            workspaceId = project.workspaceId,
            projectName = project.name,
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
