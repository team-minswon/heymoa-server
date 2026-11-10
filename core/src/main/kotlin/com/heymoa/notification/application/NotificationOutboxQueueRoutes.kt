package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

/** 알림이 큐로 넘기는 아웃박스 이벤트. */
@Component
class NotificationOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // 광고성 정보 수신 동의·철회 확인 메일([MarketingConsentEmail]). 메일을 만드는 것은 api 모듈의 큐 소비자다
        NotificationOutboxEvent.MARKETING_CONSENT_MAIL_REQUESTED.name to Destination.OUTBOUND,
    )
