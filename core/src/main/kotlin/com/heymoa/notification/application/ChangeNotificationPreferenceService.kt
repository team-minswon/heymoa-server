package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationPreferenceNotChangeableException
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** (종류, 채널) 하나를 켜고 끈다. 필수 종류·제공하지 않는 채널·다른 종류의 설정을 따르는 종류는 거절한다. */
@Service
class ChangeNotificationPreferenceService(private val notificationSettingsRepository: NotificationSettingsRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        kind: NotificationKind,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationSettings {
        if (!kind.policy.isChangeable(channel)) throw NotificationPreferenceNotChangeableException()
        notificationSettingsRepository.savePreference(userId, kind, channel, enabled)
        afterCommit {
            log.info(
                "알림 설정 변경 완료: userId={}, kind={}, channel={}, enabled={}",
                userId,
                kind,
                channel,
                enabled,
            )
        }
        return notificationSettingsRepository.find(userId)
    }
}
