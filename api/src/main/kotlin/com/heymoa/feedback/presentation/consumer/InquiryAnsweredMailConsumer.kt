package com.heymoa.feedback.presentation.consumer

import com.heymoa.feedback.application.SendInquiryAnsweredMailService
import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component

@Component
class InquiryAnsweredMailConsumer(private val send: SendInquiryAnsweredMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) = send(message.aggregateId, message.eventId)
}
