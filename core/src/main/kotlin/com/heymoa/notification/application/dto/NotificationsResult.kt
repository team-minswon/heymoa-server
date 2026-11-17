package com.heymoa.notification.application.dto

import java.time.Instant

data class NotificationsResult(
    val items: List<NotificationProjection>,
    val unreadCount: Long,
    val hasMore: Boolean,
    val serverTime: Instant,
) {
    val nextCreatedAt: Instant? get() = if (hasMore) items.lastOrNull()?.createdAt else null

    val nextNotificationId: String? get() = if (hasMore) items.lastOrNull()?.notificationId else null
}
