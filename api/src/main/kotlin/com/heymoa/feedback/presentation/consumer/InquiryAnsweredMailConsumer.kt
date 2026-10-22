package com.heymoa.feedback.presentation.consumer

import com.heymoa.feedback.application.SendInquiryAnsweredMailService
import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component

/** 큐에서 받은 문의 답변 메일 봉투 하나. 봉투에는 문의 id 만 있다. 던지면 큐가 재배달하고 3번이면 DLQ 로 간다. */
@Component
class InquiryAnsweredMailConsumer(private val send: SendInquiryAnsweredMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) = send(message.aggregateId, message.eventId)
}
