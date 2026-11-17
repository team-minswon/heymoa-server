package com.heymoa.notification.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetUnreadNotificationCountService(private val notificationQueryDao: NotificationQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, withNewTypes: Boolean = false): Long =
        notificationQueryDao.countUnreadByUserId(userId, withNewTypes)
}
