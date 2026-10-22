package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationsResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Service
class GetNotificationsService(private val notificationQueryDao: NotificationQueryDao, private val clock: Clock) {
    /**
     * **한 건 더 읽어 [NotificationsResult.hasMore] 를 정한다.** 총 개수를 세면 알림이 쌓일수록
     * 매 요청이 전건을 훑는데, 화면이 필요로 하는 것은 「더 있나」 하나다.
     *
     * 커서가 없으면 처음부터다. [withNewTypes] 는 새 web 이 붙이는 스키마 표식이다(`NotificationQueryDao`).
     */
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
