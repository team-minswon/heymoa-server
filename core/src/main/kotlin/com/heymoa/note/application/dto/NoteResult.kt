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
    /**
     * 중지 시각. `PAUSED` 노트에서만 있고 실제로 녹음이 시작된 마지막 세션의 `ended_at` 이다(목록 항목과 같은 정의, PRO-67).
     * 메일 링크로 바로 들어온 노트가 중지 일수를 셀 수 있게 상세에도 싣는다.
     */
    val pausedAt: Instant? = null,
    /** 자동 종료 예정·결과. 후속 행이 없거나 사람이 종료한 노트는 null 이라 예전 응답과 같다(노트 상세 조회만 채운다). */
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
            meetingStartedAt = note.meetingStartedAt ?: timingSnapshot.meetingStartedAt,
            meetingEndedAt = note.meetingEndedAt,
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

/**
 * 노트 응답의 자동 종료 정보(PRO-67 I19). 후속 행에서 읽고 노트 표에는 열을 두지 않는다.
 * - 중지 중이고 **자동 종료가 예고된 회의**면 [scheduledAt] 만 있다. 예고하지 않았거나 지금 실행할 수 없는 회의(기능 꺼짐·허용 목록 밖·
 *   시험 모드)에는 약속하지 않으려고 아예 내지 않는다
 * - 시스템이 종료한 회의면 [endedBy]·[reason]·[pausedAt]·[pausedBusinessDays] 가 있다
 */
data class NoteAutoEndInfo(
    val scheduledAt: Instant? = null,
    val endedBy: MeetingEndedBy? = null,
    val reason: MeetingEndReason? = null,
    val pausedAt: Instant? = null,
    val pausedBusinessDays: Int? = null,
)
