package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationsResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetNotificationsService(private val notificationQueryDao: NotificationQueryDao) {
    /**
     * **한 건 더 읽어 [NotificationsResult.hasMore] 를 정한다.** 총 개수를 세면 알림이 쌓일수록
     * 매 요청이 전건을 훑는데, 화면이 필요로 하는 것은 「더 있나」 하나다.
     *
     * 커서가 없으면 처음부터다. 전에는 최근 50개 고정이라 그 뒤를 볼 방법이 아예 없었고,
     * 뱃지의 수와 목록의 길이가 어긋났다.
     */
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        afterCreatedAt: Instant? = null,
        afterId: String? = null,
    ): NotificationsResult {
        val page = notificationQueryDao.findRecentByUserId(userId, PAGE_SIZE + 1, afterCreatedAt, afterId)
        val hasMore = page.size > PAGE_SIZE
        return NotificationsResult(
            items = if (hasMore) page.take(PAGE_SIZE.toInt()) else page,
            unreadCount = notificationQueryDao.countUnreadByUserId(userId),
            hasMore = hasMore,
        )
    }

    companion object {
        private const val PAGE_SIZE = 50L
    }
}
