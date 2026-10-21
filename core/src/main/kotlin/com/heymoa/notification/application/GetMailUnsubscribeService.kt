package com.heymoa.notification.application

import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.domain.NotificationChannel
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 수신거부 확인 화면이 여는 조회. **아무것도 바꾸지 않는다** — 메일 보안 검사기와 링크 미리보기가 먼저 열어도 꺼지지 않게.
 * 로그인이 필요 없다.
 */
@Service
class GetMailUnsubscribeService(private val handler: MailUnsubscribeHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(token: String): MailUnsubscribeResult {
        val verified = handler.verify(token)
        return MailUnsubscribeResult(
            kind = verified.settingKind,
            maskedEmail = verified.maskedEmail,
            unsubscribed = !verified.settings.choice(verified.settingKind, NotificationChannel.EMAIL),
        )
    }
}
