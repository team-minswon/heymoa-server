package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification

interface NotificationRepository {
    /** 반환값이 id·감사 시각이 채워진 모델이다. 넘긴 인스턴스는 바뀌지 않는다. */
    fun save(notification: Notification): Notification

    fun findById(id: String): Notification?

    fun findByIdForUpdate(id: String): Notification?
}
