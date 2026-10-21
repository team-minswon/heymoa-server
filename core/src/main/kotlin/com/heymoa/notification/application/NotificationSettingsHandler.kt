package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import org.springframework.stereotype.Component

/**
 * 발송 직전 확인(PRO-67). 리마인더 소비자(I17)·자동 종료 안내 소비자(I30)·알림 디스패처(I07)가 보내기 바로 전에 부른다.
 * 부르는 쪽 트랜잭션에서 읽고, 설정이 없으면 정책 표의 기본값으로 판단한다.
 */
@Component
class NotificationSettingsHandler(private val notificationSettingsRepository: NotificationSettingsRepository) {
    fun receives(userId: String, kind: NotificationKind, channel: NotificationChannel): Boolean =
        notificationSettingsRepository.find(userId).receives(kind, channel)
}
