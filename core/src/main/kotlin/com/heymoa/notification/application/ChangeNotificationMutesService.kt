package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeNotificationMutesService(private val notificationSettingsRepository: NotificationSettingsRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, muteAll: Boolean, muteEmail: Boolean): NotificationSettings {
        notificationSettingsRepository.saveMutes(userId, muteAll, muteEmail)
        afterCommit { log.info("알림 모두 끄기 변경 완료: userId={}, muteAll={}, muteEmail={}", userId, muteAll, muteEmail) }
        return notificationSettingsRepository.find(userId)
    }
}
