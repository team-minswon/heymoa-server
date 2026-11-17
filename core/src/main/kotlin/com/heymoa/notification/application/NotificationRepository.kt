package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import java.time.Instant

interface NotificationRepository {
    fun save(notification: Notification): Notification

    /** 새 알림을 넣고 그 id 를 돌려줍니다. 같은 사용자에게 같은 `dedupeKey` 의 행이 이미 있으면 넣지 않고 null 입니다(예외가 아닙니다). */
    fun insertIfAbsent(notification: Notification): String?

    fun findById(id: String): Notification?

    fun findByIdForUpdate(id: String): Notification?

    fun markAllRead(userId: String, upTo: Instant, now: Instant): Int
}
