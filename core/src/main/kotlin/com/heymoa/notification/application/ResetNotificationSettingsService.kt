package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ResetNotificationSettingsService(private val notificationSettingsRepository: NotificationSettingsRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String): NotificationSettings {
        notificationSettingsRepository.reset(userId)
        afterCommit { log.info("알림 설정 초기화 완료: userId={}", userId) }
        return notificationSettingsRepository.find(userId)
    }
}
