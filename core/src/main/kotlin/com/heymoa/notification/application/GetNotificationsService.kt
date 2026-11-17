package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationsResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Service
class GetNotificationsService(private val notificationQueryDao: NotificationQueryDao, private val clock: Clock) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        afterCreatedAt: Instant? = null,
        afterId: String? = null,
        limit: Int = DEFAULT_LIMIT,
        filter: NotificationFilter = NotificationFilter.ALL,
        withNewTypes: Boolean = false,
    ): NotificationsResult {
        val now = clock.instant()
        val page = notificationQueryDao.findRecentByUserId(
            userId,
            limit + 1L,
            afterCreatedAt,
            afterId,
            filter,
            withNewTypes,
            now,
        )
        val hasMore = page.size > limit
        return NotificationsResult(
            items = if (hasMore) page.take(limit) else page,
            unreadCount = notificationQueryDao.countUnreadByUserId(userId, withNewTypes),
            hasMore = hasMore,
            serverTime = now,
        )
    }

    companion object {
        const val DEFAULT_LIMIT = 50
    }
}
