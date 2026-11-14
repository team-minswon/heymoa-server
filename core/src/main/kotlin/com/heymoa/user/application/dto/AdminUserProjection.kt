package com.heymoa.user.application.dto

import java.time.Instant

/**
 * 운영자 사용자 목록의 한 줄(APP-1615). 뜻은 운영자가 쓰던 재방문 메일 대상 쿼리와 같다.
 *
 * - [lastLoginAt]·[lastActiveAt]: 로그인 세션 `created_at`·`updated_at` 의 최댓값
 * - [meetingCount]·[lastMeetingAt]: 이 사용자가 시작한 회의(`notes.meeting_started_by_user_id`, 시작 시각이 있는 것)
 * - [teamRecorded]: 소속 워크스페이스 어디에든 시작된 회의가 하나라도 있다
 * - [testWorkspaceMember]: 시험 워크스페이스(`app.metrics.test-workspace-ids`) 소속이다
 * - [onboardingMailSentAt]: 첫 가입 안내 메일이 보내진(`SENT`) 시각
 */
data class AdminUserProjection(
    val userId: String,
    val name: String,
    val email: String,
    val language: String?,
    val createdAt: Instant,
    val firstRecordingAt: Instant?,
    val lastLoginAt: Instant?,
    val lastActiveAt: Instant?,
    val meetingCount: Long,
    val lastMeetingAt: Instant?,
    val workspaceCount: Long,
    val teamRecorded: Boolean,
    val testWorkspaceMember: Boolean,
    val emailMuted: Boolean,
    val onboardingMailSentAt: Instant?,
)

/** 한 쪽. [hasMore] 면 마지막 줄의 `(createdAt, userId)` 가 다음 커서다. */
data class AdminUserPage(val items: List<AdminUserProjection>, val hasMore: Boolean)
