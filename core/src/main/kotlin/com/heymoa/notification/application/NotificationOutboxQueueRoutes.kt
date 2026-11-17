package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

@Component
class NotificationOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        NotificationOutboxEvent.MARKETING_CONSENT_MAIL_REQUESTED.name to Destination.OUTBOUND,
    )
