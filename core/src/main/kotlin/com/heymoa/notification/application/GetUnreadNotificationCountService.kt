package com.heymoa.notification.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 안 읽은 개수만 돌려주는 가벼운 조회(APP-1337). 배지가 60초 폴링으로 부른다. 목록과 같은 기준으로 센다. */
@Service
class GetUnreadNotificationCountService(private val notificationQueryDao: NotificationQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, withNewTypes: Boolean = false): Long =
        notificationQueryDao.countUnreadByUserId(userId, withNewTypes)
}
