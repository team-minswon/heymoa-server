package com.heymoa.user.application.dto

import java.time.Instant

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

data class AdminUserPage(val items: List<AdminUserProjection>, val hasMore: Boolean)
