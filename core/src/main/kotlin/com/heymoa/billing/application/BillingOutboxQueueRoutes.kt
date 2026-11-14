package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

/** 결제가 큐로 넘기는 아웃박스 이벤트(APP-1560). 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class BillingOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED.name to Destination.OUTBOUND,
    )
