package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

@Component
class BillingOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED.name to Destination.OUTBOUND,
    )
