package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationsResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNotificationsService(private val notificationQueryDao: NotificationQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): NotificationsResult = NotificationsResult(
        items = notificationQueryDao.findRecentByUserId(userId, RECENT_LIMIT),
        unreadCount = notificationQueryDao.countUnreadByUserId(userId),
    )

    companion object {
        // ponytail: 최근 50개 고정, cursor 페이지네이션은 알림 양이 문제되면 추가
        private const val RECENT_LIMIT = 50L
    }
}
