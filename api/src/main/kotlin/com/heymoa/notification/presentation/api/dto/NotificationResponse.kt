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
) {
    companion object {
        fun from(invitation: NotificationProjection.Invitation): NotificationInvitationResponse =
            NotificationInvitationResponse(
                invitationId = invitation.invitationId,
                status = invitation.status,
                role = invitation.role,
                workspaceId = invitation.workspaceId,
                workspaceName = invitation.workspaceName,
                inviterName = invitation.inviterName,
                expiresAt = invitation.expiresAt,
            )
    }
}

/** 알림을 만든 순간의 표시용 값. 종류마다 채워지는 칸이 다르고 나머지는 null 입니다. */
data class NotificationPayloadResponse(
    val workspaceId: String?,
    val workspaceName: String?,
    val invitationId: String?,
    val inviterUserId: String?,
    val noteId: String?,
    val noteTitle: String?,
    val autoEnded: Boolean?,
    val pausedBusinessDays: Int?,
    val feedbackId: String?,
) {
    companion object {
        fun from(payload: Map<String, Any?>): NotificationPayloadResponse = NotificationPayloadResponse(
            workspaceId = payload["workspaceId"] as? String,
            workspaceName = payload["workspaceName"] as? String,
            invitationId = payload["invitationId"] as? String,
            inviterUserId = payload["inviterUserId"] as? String,
            noteId = payload["noteId"] as? String,
            noteTitle = payload["noteTitle"] as? String,
            autoEnded = payload["autoEnded"] as? Boolean,
            pausedBusinessDays = (payload["pausedBusinessDays"] as? Number)?.toInt(),
            feedbackId = payload["feedbackId"] as? String,
        )
    }
}

data class NotificationResponse(
    val notificationId: String,
    val type: NotificationType,
    val readAt: Instant?,
    val createdAt: Instant,
    val invitation: NotificationInvitationResponse?,
    val payload: NotificationPayloadResponse?,
) {
    companion object {
        fun from(projection: NotificationProjection): NotificationResponse = NotificationResponse(
            notificationId = projection.notificationId,
            type = projection.type,
            readAt = projection.readAt,
            createdAt = projection.createdAt,
            invitation = projection.invitation?.let(NotificationInvitationResponse::from),
            payload = projection.payload?.let(NotificationPayloadResponse::from),
        )
    }
}

/** 다음 요청이 그대로 실어 보낼 커서입니다. 더 없으면 둘 다 null 입니다. */
data class NotificationListResponse(
    val notifications: List<NotificationResponse>,
    val unreadCount: Long,
    val hasMore: Boolean,
    val nextCreatedAt: Instant?,
    val nextNotificationId: String?,
    val serverTime: Instant,
) {
    companion object {
        fun from(result: NotificationsResult): NotificationListResponse = NotificationListResponse(
            notifications = result.items.map(NotificationResponse::from),
            unreadCount = result.unreadCount,
            hasMore = result.hasMore,
            nextCreatedAt = result.nextCreatedAt,
            nextNotificationId = result.nextNotificationId,
            serverTime = result.serverTime,
        )
    }
}

data class MarkNotificationReadResponse(val notificationId: String)

data class UnreadNotificationCountResponse(val unreadCount: Long)

data class MarkAllNotificationsReadRequest(val upTo: Instant)

data class MarkAllNotificationsReadResponse(val readCount: Int)
