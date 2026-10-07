package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

/** 조회 결과다. `@QueryProjection` 은 영속 모듈의 `NotificationRow` 가 갖고, 이 타입으로 옮겨 돌려준다. */
data class NotificationProjection(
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
