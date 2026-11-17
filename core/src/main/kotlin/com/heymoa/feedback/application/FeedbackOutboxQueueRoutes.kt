package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

@Component
class FeedbackOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name to Destination.OUTBOUND,
    )
