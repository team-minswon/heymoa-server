package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 「기본값으로 되돌리기」. 두 번 불러도 결과가 같고 필수 알림은 원래 설정과 무관하다. */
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
