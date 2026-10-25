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

/**
 * 광고성 정보(제품 소식·혜택 메일) 수신 동의를 바꾼다(APP-1392). 실제로 바뀌었을 때만 확인 메일을 아웃박스에 쓰고 제품 사건을 남긴다 —
 * 같은 값을 다시 보내면(이중 클릭·재시도) 아무것도 쓰지 않고 지금 설정을 돌려준다. 확인 메일은 정보통신망법 제50조의 처리 결과 통지다.
 */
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
