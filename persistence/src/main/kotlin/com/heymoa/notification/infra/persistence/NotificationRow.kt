package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [NotificationProjection] 으로 나간다. */
data class NotificationRow @QueryProjection constructor(
    val notificationId: String,
    val type: String,
    val readAt: Instant?,
    val createdAt: Instant,
    val invitationId: String,
    val invitationStatus: WorkspaceInvitationStatus,
    val role: WorkspaceMemberRole,
    val workspaceId: String,
    val workspaceName: String,
    val inviterName: String,
    val expiresAt: Instant,
) {
    fun toProjection(): NotificationProjection = NotificationProjection(
        notificationId = notificationId,
        type = NotificationType.valueOf(type),
        readAt = readAt,
        createdAt = createdAt,
        invitationId = invitationId,
        invitationStatus = invitationStatus,
        role = role,
        workspaceId = workspaceId,
        workspaceName = workspaceName,
        inviterName = inviterName,
        expiresAt = expiresAt,
    )
}
