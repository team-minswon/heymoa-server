package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 「인앱 알림 모두 끄기」(웹만)·「메일 모두 끄기」(메일만). 서로 독립이다. 종류별 선택은 지우지 않아 풀면 이전 선택이 돌아온다. */
@Service
class ChangeNotificationMutesService(private val notificationSettingsRepository: NotificationSettingsRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, muteAll: Boolean, muteEmail: Boolean): NotificationSettings {
        notificationSettingsRepository.saveMutes(userId, muteAll, muteEmail)
        // 「알림·메일이 안 온다」 신고에서 언제 무엇을 껐는지 본다
        afterCommit { log.info("알림 모두 끄기 변경 완료: userId={}, muteAll={}, muteEmail={}", userId, muteAll, muteEmail) }
        return notificationSettingsRepository.find(userId)
    }
}
