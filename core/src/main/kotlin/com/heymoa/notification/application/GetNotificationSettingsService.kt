package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationSettings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNotificationSettingsService(private val notificationSettingsRepository: NotificationSettingsRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): NotificationSettings = notificationSettingsRepository.find(userId)
}
