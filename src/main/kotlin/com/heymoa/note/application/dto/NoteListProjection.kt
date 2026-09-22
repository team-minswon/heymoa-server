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
    val meetingStartedBy: NoteUserInfo?,
    val participants: List<NoteParticipantInfo>,
)
