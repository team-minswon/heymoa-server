package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.ProjectView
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
    /**
     * 서버가 찍은 종료 시각. 없으면 아직 안 끝났다.
     *
     * 이것이 없는 동안 web 이 종료를 누른 **브라우저의 `Date.now()`** 로 낙관적 캐시를
     * 계산했다 — 시계가 서로 다른 두 사람이 같은 회의를 다른 길이로 본다.
     */
    val meetingEndedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteParticipantInfo>,
    /** 사용자가 적은 회의 주제. 없으면 null. */
    val contextTopic: String? = null,
    /** 사용자가 적은 회의 배경. 없으면 null. */
    val contextBackground: String? = null,
) {
    companion object {
        fun from(
            note: Note,
            project: ProjectView,
            meetingStartedBy: NoteUserInfo?,
            timingSnapshot: NoteTimingSnapshot,
            participants: List<NoteParticipantInfo>,
        ): NoteResult = NoteResult(
            noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." },
            projectId = note.projectId,
            workspaceId = project.workspaceId,
            projectName = project.name,
            title = note.title,
            createdAt = requireNotNull(note.createdAt) { "저장된 노트의 생성 시각이 없습니다." },
            updatedAt = requireNotNull(note.updatedAt) { "저장된 노트의 수정 시각이 없습니다." },
            meetingStatus = note.meetingStatus,
            meetingStartedAt = note.meetingStartedAt ?: timingSnapshot.meetingStartedAt,
            meetingEndedAt = note.meetingEndedAt,
            recordedDurationMs = timingSnapshot.recordedDurationMs,
            activeSessionStartedAt = timingSnapshot.activeSessionStartedAt,
            meetingStartedBy = meetingStartedBy,
            participants = participants,
            contextTopic = note.contextTopic,
            contextBackground = note.contextBackground,
        )
    }
}
