package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

open class OutboxQueueRoutes(private val producer: MessageProducer, private vararg val routes: Pair<String, String>) {
    val dispatchers: List<OutboxDispatcher>
        get() = routes.map { (eventType, destination) -> QueueDispatcher(eventType, destination) }

    private inner class QueueDispatcher(override val eventType: String, private val destination: String) :
        OutboxDispatcher {
        override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(destination, event))
    }
}
