package com.heymoa.notification.presentation.consumer

import com.heymoa.notification.application.SendMarketingConsentMailService
import com.heymoa.notification.domain.NotificationOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component
import java.time.Instant

/** 광고성 정보 수신 동의·철회 확인 메일 봉투(APP-1392). 던지면 큐가 재배달하고 3번이면 DLQ 로 간다. */
@Component
class MarketingConsentMailConsumer(private val send: SendMarketingConsentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = NotificationOutboxEvent.MARKETING_CONSENT_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) = send(
        userId = message.aggregateId,
        agreed = message.payload["agreed"] as Boolean,
        changedAt = Instant.parse(message.payload["changedAt"] as String),
    )
}
