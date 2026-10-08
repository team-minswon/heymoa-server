package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.application.dto.NotificationsResult
import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class NotificationInvitationResponse(
    val invitationId: String,
    val status: WorkspaceInvitationStatus,
    val role: WorkspaceMemberRole,
    val workspaceId: String,
    val workspaceName: String,
    val inviterName: String,
    val expiresAt: Instant,
)

data class NotificationResponse(
    val notificationId: String,
    val type: NotificationType,
    val readAt: Instant?,
    val createdAt: Instant,
    val invitation: NotificationInvitationResponse,
) {
    companion object {
        fun from(projection: NotificationProjection): NotificationResponse = NotificationResponse(
            notificationId = projection.notificationId,
            type = projection.type,
            readAt = projection.readAt,
            createdAt = projection.createdAt,
            invitation = NotificationInvitationResponse(
                invitationId = projection.invitationId,
                status = projection.invitationStatus,
                role = projection.role,
                workspaceId = projection.workspaceId,
                workspaceName = projection.workspaceName,
                inviterName = projection.inviterName,
                expiresAt = projection.expiresAt,
            ),
        )
    }
}

/**
 * [nextCreatedAt]·[nextNotificationId] 는 다음 요청이 **그대로 실어 보낼** 커서다. 더 없으면
 * 둘 다 null 이다 — 화면이 마지막 원소에서 직접 뽑지 않게 서버가 준다.
 */
data class NotificationListResponse(
    val notifications: List<NotificationResponse>,
    val unreadCount: Long,
    val hasMore: Boolean,
    val nextCreatedAt: Instant?,
    val nextNotificationId: String?,
) {
    companion object {
        fun from(result: NotificationsResult): NotificationListResponse = NotificationListResponse(
            notifications = result.items.map(NotificationResponse::from),
            unreadCount = result.unreadCount,
            hasMore = result.hasMore,
            nextCreatedAt = result.nextCreatedAt,
            nextNotificationId = result.nextNotificationId,
        )
    }
}

data class MarkNotificationReadResponse(val notificationId: String)
