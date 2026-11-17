package com.heymoa.shared.application.event

/** 알림 디스패처가 동기로 받아, 발행한 트랜잭션 안에서 행이 생기고 던지면 그 트랜잭션도 롤백됩니다. */
data class NotificationRequested(
    val kind: String,
    val recipientUserId: String,
    val resourceId: String,
    val payload: Map<String, Any?>,
    val workspaceId: String?,
    /** `(user_id, dedupe_key)` 유일 제약이 같은 사건의 알림을 사용자당 한 행으로 지킵니다. DB 상한 100자. */
    val dedupeKey: String = "$kind:$resourceId",
)
