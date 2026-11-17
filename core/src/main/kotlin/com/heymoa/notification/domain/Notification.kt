package com.heymoa.notification.domain

import java.time.Instant

/** [type] 은 enum 이 아니라 저장된 문자열 그대로입니다. 롤백한 옛 판이나 모르는 종류의 행을 읽어도 변환에 실패하지 않게 합니다. */
class Notification private constructor(
    val id: String?,
    val userId: String,
    val type: String,
    val resourceId: String,
    val payload: Map<String, Any?>?,
    val dedupeKey: String?,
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
        fun create(
            recipientUserId: String,
            type: NotificationType,
            resourceId: String,
            payload: Map<String, Any?>? = null,
            dedupeKey: String? = null,
        ): Notification = Notification(
            id = null,
            userId = recipientUserId,
            type = type.name,
            resourceId = resourceId,
            payload = payload,
            dedupeKey = dedupeKey,
            readAt = null,
            createdAt = null,
            updatedAt = null,
        )

        fun workspaceInvitation(recipientUserId: String, invitationId: String): Notification =
            create(recipientUserId, NotificationType.WORKSPACE_INVITATION, invitationId)

        fun restore(
            id: String,
            userId: String,
            type: String,
            resourceId: String,
            payload: Map<String, Any?>?,
            dedupeKey: String?,
            readAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
        ): Notification = Notification(id, userId, type, resourceId, payload, dedupeKey, readAt, createdAt, updatedAt)
    }
}
