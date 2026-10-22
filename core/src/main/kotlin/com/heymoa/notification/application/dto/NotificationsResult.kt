package com.heymoa.notification.application.dto

import java.time.Instant

/**
 * [hasMore] 는 **한 건 더 읽어서** 정한다. 총 개수를 세면 알림이 쌓일수록 매 요청이 전건을
 * 훑는데, 화면이 필요로 하는 것은 「더 있나」 하나다.
 *
 * [serverTime] 은 이 목록을 읽은 서버 시각이다. 「모두 읽음」이 이 값을 기준 시각(`upTo`)으로 실어 보내, 목록을 본 뒤 도착한 알림은
 * 읽음이 되지 않는다(APP-1337).
 */
data class NotificationsResult(
    val items: List<NotificationProjection>,
    val unreadCount: Long,
    val hasMore: Boolean,
    val serverTime: Instant,
) {
    /** 다음 요청이 그대로 실어 보낼 커서. 더 없으면 null 이다. */
    val nextCreatedAt: Instant? get() = if (hasMore) items.lastOrNull()?.createdAt else null

    val nextNotificationId: String? get() = if (hasMore) items.lastOrNull()?.notificationId else null
}
