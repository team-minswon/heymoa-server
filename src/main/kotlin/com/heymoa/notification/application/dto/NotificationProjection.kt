package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NotificationProjection @QueryProjection constructor(
    val notificationId: String,
    val type: NotificationType,
    val readAt: Instant?,
    val createdAt: Instant,
    val invitationId: String,
    val invitationStatus: WorkspaceInvitationStatus,
    val role: WorkspaceMemberRole,
    val workspaceId: String,
    val workspaceName: String,
    val inviterName: String,
    val expiresAt: Instant,
)
