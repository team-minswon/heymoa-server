package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/**
 * Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [NotificationProjection] 으로 나간다.
 * 초대 쪽 열은 outer join 이라 원본이 없으면 null 이다.
 */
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
    /** 조회가 아는 종류만 고르므로 [type] 변환은 실패하지 않는다. 초대 원본이 하나라도 비면 초대 정보 없이 낸다. */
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
