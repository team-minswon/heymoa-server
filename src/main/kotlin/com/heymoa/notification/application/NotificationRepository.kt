package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification

interface NotificationRepository {
    fun save(notification: Notification): Notification

    fun findById(id: String): Notification?

    fun findByIdForUpdate(id: String): Notification?
}
