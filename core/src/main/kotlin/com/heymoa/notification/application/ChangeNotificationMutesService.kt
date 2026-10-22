package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationSettings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 「인앱 알림 모두 끄기」(웹만)·「메일 모두 끄기」(메일만). 서로 독립이다. 종류별 선택은 지우지 않아 풀면 이전 선택이 돌아온다. */
@Service
class ChangeNotificationMutesService(private val notificationSettingsRepository: NotificationSettingsRepository) {
    @Transactional
    operator fun invoke(userId: String, muteAll: Boolean, muteEmail: Boolean): NotificationSettings {
        notificationSettingsRepository.saveMutes(userId, muteAll, muteEmail)
        return notificationSettingsRepository.find(userId)
    }
}
