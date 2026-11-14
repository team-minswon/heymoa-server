package com.heymoa.user.presentation.api.dto

import com.heymoa.user.application.dto.AdminUserPage
import com.heymoa.user.application.dto.AdminUserProjection
import java.time.Instant

data class AdminUserResponse(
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
) {
    companion object {
        fun from(user: AdminUserProjection) = AdminUserResponse(
            userId = user.userId,
            name = user.name,
            email = user.email,
            language = user.language,
            createdAt = user.createdAt,
            firstRecordingAt = user.firstRecordingAt,
            lastLoginAt = user.lastLoginAt,
            lastActiveAt = user.lastActiveAt,
            meetingCount = user.meetingCount,
            lastMeetingAt = user.lastMeetingAt,
            workspaceCount = user.workspaceCount,
            teamRecorded = user.teamRecorded,
            testWorkspaceMember = user.testWorkspaceMember,
            emailMuted = user.emailMuted,
            onboardingMailSentAt = user.onboardingMailSentAt,
        )
    }
}

/** 다음 쪽은 [nextCreatedAt]·[nextUserId] 를 둘 다 `afterCreatedAt`·`afterUserId` 로 넘긴다. [hasMore] 가 false 면 둘 다 null 이다. */
data class AdminUserListResponse(
    val users: List<AdminUserResponse>,
    val hasMore: Boolean,
    val nextCreatedAt: Instant?,
    val nextUserId: String?,
) {
    companion object {
        fun from(page: AdminUserPage): AdminUserListResponse {
            val last = page.items.lastOrNull()?.takeIf { page.hasMore }
            return AdminUserListResponse(
                page.items.map(AdminUserResponse::from),
                page.hasMore,
                last?.createdAt,
                last?.userId,
            )
        }
    }
}
