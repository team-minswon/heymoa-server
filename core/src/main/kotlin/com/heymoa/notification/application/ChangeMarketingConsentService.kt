package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationOutboxEvent
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 실제로 바뀌었을 때만 확인 메일을 아웃박스에 씁니다. 확인 메일은 정보통신망법 제50조의 처리 결과 통지입니다. */
@Service
class ChangeMarketingConsentService(
    private val notificationSettingsRepository: NotificationSettingsRepository,
    private val outbox: OutboxEventRepository,
    private val productEvents: ProductEvents,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, agreed: Boolean): NotificationSettings {
        val now = clock.instant()
        if (notificationSettingsRepository.changeMarketingConsent(userId, agreed, now)) {
            outbox.save(
                OutboxEvent.of(
                    eventType = NotificationOutboxEvent.MARKETING_CONSENT_MAIL_REQUESTED.name,
                    aggregateId = userId,
                    groupKey = userId,
                    payload = mapOf("agreed" to agreed, "changedAt" to now.toString()),
                    now = now,
                ),
            )
            productEvents.record(
                ProductEvent(
                    ProductEventName.MARKETING_CONSENT_CHANGED,
                    userId,
                    properties = mapOf("agreed" to agreed),
                ),
            )
            afterCommit { log.info("광고성 정보 수신 동의 변경 완료: userId={}, agreed={}", userId, agreed) }
        }
        return notificationSettingsRepository.find(userId)
    }
}
