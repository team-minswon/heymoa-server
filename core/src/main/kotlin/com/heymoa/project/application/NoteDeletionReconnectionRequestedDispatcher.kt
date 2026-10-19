package com.heymoa.project.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

@Component
class NoteDeletionReconnectionRequestedDispatcher(private val producer: MessageProducer) : OutboxDispatcher {
    override val eventType = EVENT_TYPE
    override fun dispatch(event: OutboxEvent) {
        producer.send(ProduceMessageCommand.of(Destination.ANALYSIS, event))
    }

    companion object {
        const val EVENT_TYPE = "NOTE_DELETION_RECONNECTION_REQUESTED"
    }
}
