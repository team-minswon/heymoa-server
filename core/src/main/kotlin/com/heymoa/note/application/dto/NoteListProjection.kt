package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class NoteListProjection(
    val noteId: String,
    val projectId: String,
    /**
     * 워크스페이스 단위로 목록을 받으면 노트마다 프로젝트가 다르다. 이름이 없으면 화면이
     * 프로젝트 목록을 따로 받아 id 로 맞춰야 하고, 그것이 곧 팬아웃이다.
     */
    val projectName: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val lastRecordedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    /**
     * 중지 시각. `PAUSED` 노트에서만 값이 있고, 실제로 녹음이 시작된 마지막 세션(`started_at` 이 있는 세션)의 `ended_at` 이다.
     * READY 만료로 끝난 시도는 녹음이 시작되지 않았으므로 기산점이 아니다. [lastRecordedAt] 은 그 세션의 **시작** 시각이라 다르다.
     */
    val pausedAt: Instant?,
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteParticipantInfo>,
)
