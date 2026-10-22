package com.heymoa.notification.domain

import java.time.Instant

/**
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `NotificationEntity` 가 한다(APP-949).
 *
 * [id] 와 감사 시각([createdAt]·[updatedAt])은 **저장 전에는 null** 이고, 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 * 저장에 넘긴 인스턴스는 저장 뒤에도 id 가 없다 — 저장 뒤에 id 가 필요하면 `save` 의 반환값을 쓴다.
 *
 * [type] 은 enum 이 아니라 저장된 문자열 그대로다(APP-1332). 롤백한 옛 판이나 아직 모르는 종류의 행을 읽어도 변환에 실패하지
 * 않게 하려는 것이다 — 목록에 낼 종류는 조회가 [NotificationType] 으로 거른다. [payload] 는 목록을 그리는 표시용 값의 사본,
 * [dedupeKey] 는 같은 사건의 알림이 두 번 생기지 않게 하는 키(`(user_id, dedupe_key)` 유일)다. 옛 행은 둘 다 null 이다.
 */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 새 알림은 만들 수 없다. */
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
