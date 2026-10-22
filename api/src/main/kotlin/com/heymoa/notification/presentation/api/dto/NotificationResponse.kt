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

/**
 * 알림을 만든 순간의 표시용 값(APP-1337). 종류마다 채워지는 칸이 다르고 나머지는 null 이다. 문장·사람 이름은 싣지 않는다 —
 * 문장은 web 의 문구 파일이 언어 설정에 맞춰 만든다.
 */
data class NotificationPayloadResponse(
    val workspaceId: String?,
    val workspaceName: String?,
    val invitationId: String?,
    val inviterUserId: String?,
    val noteId: String?,
    val noteTitle: String?,
    val autoEnded: Boolean?,
    val pausedBusinessDays: Int?,
    /** 문의 답변(INQUIRY_ANSWERED)이 가리키는 문의(APP-1398). */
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
