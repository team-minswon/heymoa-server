package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

@Component
class AgentChatOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        AgentChatOutboxEvent.TITLE_REQUESTED.name to Destination.OUTBOUND,
    )
