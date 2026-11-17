package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NotificationRow @QueryProjection constructor(
    val notificationId: String,
    val type: String,
    val readAt: Instant?,
    val createdAt: Instant,
    val payload: Map<String, Any>?,
    val invitationId: String?,
    val invitationStatus: WorkspaceInvitationStatus?,
    val role: WorkspaceMemberRole?,
    val workspaceId: String?,
    val workspaceName: String?,
    val inviterName: String?,
    val expiresAt: Instant?,
) {
    fun toProjection(): NotificationProjection = NotificationProjection(
        notificationId = notificationId,
        type = NotificationType.valueOf(type),
        readAt = readAt,
        createdAt = createdAt,
        payload = payload,
        invitation = invitation(),
    )

    private fun invitation(): NotificationProjection.Invitation? {
        if (invitationId == null || invitationStatus == null || role == null || workspaceId == null ||
            workspaceName == null || inviterName == null || expiresAt == null
        ) {
            return null
        }
        return NotificationProjection.Invitation(
            invitationId = invitationId,
            status = invitationStatus,
            role = role,
            workspaceId = workspaceId,
            workspaceName = workspaceName,
            inviterName = inviterName,
            expiresAt = expiresAt,
        )
    }
}
