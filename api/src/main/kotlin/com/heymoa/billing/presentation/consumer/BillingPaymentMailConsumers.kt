package com.heymoa.billing.presentation.consumer

import com.heymoa.billing.application.SendBillingPaymentMailService
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.domain.MailKind
import org.springframework.stereotype.Component

/** 결제 완료 메일 봉투(APP-1560). 던지면 큐가 재배달하고 3번이면 DLQ 로 간다. 결제 상태는 건드리지 않는다. */
@Component
class PaymentCompletedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(MailKind.PAYMENT_COMPLETED, message.aggregateId, message.payload["recipientUserId"] as String)
}

/** 환불 완료 메일 봉투(APP-1560). [PaymentCompletedMailConsumer] 와 같다. */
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

/** 결제 미승인 메일 봉투(APP-1600). [PaymentCompletedMailConsumer] 와 같다. */
@Component
class PaymentNotApprovedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(MailKind.PAYMENT_NOT_APPROVED, message.aggregateId, message.payload["recipientUserId"] as String)
}

/** 갱신 미승인·카드 재등록 안내 메일 봉투(APP-1623). 집계 id 는 갱신 cycle id 이고 ADMIN 마다 한 통이다. */
@Component
class PaymentDeclinedMailConsumer(private val send: SendBillingPaymentMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(MailKind.PAYMENT_DECLINED, message.aggregateId, message.payload["recipientUserId"] as String)
}
