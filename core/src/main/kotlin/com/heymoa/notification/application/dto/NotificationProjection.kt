package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

/**
 * 조회 결과다. Querydsl 투영 생성자는 영속 모듈의 `NotificationRow` 가 갖고, 이 타입으로 옮겨 돌려준다.
 *
 * [invitation] 은 초대 알림이고 원본(초대·워크스페이스·초대자)이 살아 있을 때만 있다 — 처리 상태와 초대자 표시 이름은 살아 있는
 * 값이어야 해서 [payload] 의 사본으로 대신하지 않는다. [payload] 는 알림을 만든 순간의 표시용 값이고 옛 행은 null 이다(APP-1337).
 */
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
