package com.heymoa.billing.presentation.consumer

import com.heymoa.billing.application.SendBillingPaymentMailService
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.domain.MailKind
import org.springframework.stereotype.Component

@Component
class PaymentCompletedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(MailKind.PAYMENT_COMPLETED, message.aggregateId, message.payload["recipientUserId"] as String)
}

@Component
class PaymentRefundedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) = send(
        MailKind.PAYMENT_REFUNDED,
        message.aggregateId,
        message.payload["recipientUserId"] as String,
        message.payload["proEnded"] == true,
    )
}

@Component
class PaymentNotApprovedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(MailKind.PAYMENT_NOT_APPROVED, message.aggregateId, message.payload["recipientUserId"] as String)
}

@Component
class PaymentDeclinedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(MailKind.PAYMENT_DECLINED, message.aggregateId, message.payload["recipientUserId"] as String)
}
