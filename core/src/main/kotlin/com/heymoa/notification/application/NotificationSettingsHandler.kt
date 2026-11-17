package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import org.springframework.stereotype.Component

@Component
class NotificationSettingsHandler(private val notificationSettingsRepository: NotificationSettingsRepository) {
    fun receives(userId: String, kind: NotificationKind, channel: NotificationChannel): Boolean =
        notificationSettingsRepository.find(userId).receives(kind, channel)
}
