package com.heymoa.notification.domain

import java.time.Instant

/**
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `NotificationEntity` 가 한다(APP-949).
 *
 * [id] 와 감사 시각([createdAt]·[updatedAt])은 **저장 전에는 null** 이고, 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 * 저장에 넘긴 인스턴스는 저장 뒤에도 id 가 없다 — 저장 뒤에 id 가 필요하면 `save` 의 반환값을 쓴다.
 */
class Notification private constructor(
    val id: String?,
    val userId: String,
    val type: NotificationType,
    val resourceId: String,
    readAt: Instant?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var readAt: Instant? = readAt
        private set

    fun markRead(now: Instant) {
        if (readAt == null) {
            readAt = now
        }
    }

    companion object {
        fun workspaceInvitation(recipientUserId: String, invitationId: String): Notification = Notification(
            id = null,
            userId = recipientUserId,
            type = NotificationType.WORKSPACE_INVITATION,
            resourceId = invitationId,
            readAt = null,
            createdAt = null,
            updatedAt = null,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 새 알림은 만들 수 없다. */
        fun restore(
            id: String,
            userId: String,
            type: NotificationType,
            resourceId: String,
            readAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
        ): Notification = Notification(id, userId, type, resourceId, readAt, createdAt, updatedAt)
    }
}
