package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import org.springframework.stereotype.Component
import java.time.Instant

/** 광고성 정보 수신 동의·철회 확인 한 통(APP-1392). 광고가 아닌 필수 안내라 `(광고)` 표기도 수신거부 링크도 없다. */
data class MarketingConsentEmail(
    val userId: String,
    override val to: String,
    val agreed: Boolean,
    val changedAt: Instant,
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.MARKETING_CONSENT_CHANGED
    override val referenceId get() = userId
    override val fromName get() = "HeyMoa"
}

/** 확인 메일 아웃박스 행을 큐로 보낸다. 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class MarketingConsentMailDispatcher(private val producer: MessageProducer) : OutboxDispatcher {
    override val eventType = NotificationOutboxEvent.MARKETING_CONSENT_MAIL_REQUESTED.name

    override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
}
