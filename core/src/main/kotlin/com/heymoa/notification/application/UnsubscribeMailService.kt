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
        log.info(
            "메일 수신거부: userId={}, kind={}, setting={}, via={}, changed={}",
            verified.userId,
            verified.mailKind,
            verified.settingKind,
            via.wire,
            changed,
        )
        return handler.result(verified, unsubscribed = true)
    }
}
