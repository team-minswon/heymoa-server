package com.heymoa.notification.application

import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.application.dto.UnsubscribeVia
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 토큰의 설정 항목 메일을 끈다. 멱등이다 — 이미 꺼져 있으면 아무것도 쓰지 않고 같은 결과를 돌려준다. 원클릭 요청과 확인 화면의
 * 버튼이 같은 길이고, 토큰으로는 **끄는 것만** 한다. 다시 켜기는 로그인한 설정 화면이 한다.
 */
@Service
class UnsubscribeMailService(
    private val handler: MailUnsubscribeHandler,
    private val settingsRepository: NotificationSettingsRepository,
    private val productEvents: ProductEvents,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(token: String, via: UnsubscribeVia): MailUnsubscribeResult {
        val verified = handler.verify(token)
        val changed = verified.settings.choice(verified.settingKind, NotificationChannel.EMAIL)
        if (changed) {
            settingsRepository.savePreference(verified.userId, verified.settingKind, NotificationChannel.EMAIL, false)
            productEvents.record(
                ProductEvent(
                    ProductEventName.EMAIL_UNSUBSCRIBED,
                    verified.userId,
                    properties = mapOf("kind" to verified.mailKind.name.lowercase(), "via" to via.wire),
                ),
            )
        }
        // 이메일은 남기지 않는다 — 사용자 id 와 종류만
        log.info(
            "메일 수신거부: userId={}, kind={}, setting={}, via={}, changed={}",
            verified.userId,
            verified.mailKind,
            verified.settingKind,
            via.wire,
            changed,
        )
        return MailUnsubscribeResult(verified.settingKind, verified.maskedEmail, unsubscribed = true)
    }
}
