package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class NotificationProjection(
    val notificationId: String,
    val type: NotificationType,
    val readAt: Instant?,
    val createdAt: Instant,
    val payload: Map<String, Any?>?,
    val invitation: Invitation?,
) {
    data class Invitation(
        val invitationId: String,
        val status: WorkspaceInvitationStatus,
        val role: WorkspaceMemberRole,
        val workspaceId: String,
        val workspaceName: String,
        val inviterName: String,
        val expiresAt: Instant,
    )
}
