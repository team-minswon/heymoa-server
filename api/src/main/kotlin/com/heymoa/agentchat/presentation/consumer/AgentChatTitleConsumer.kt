package com.heymoa.agentchat.presentation.consumer

import com.heymoa.agentchat.application.ApplyAiAgentChatTitleService
import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component

@Component
class AgentChatTitleConsumer(private val apply: ApplyAiAgentChatTitleService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = AgentChatOutboxEvent.TITLE_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        apply(message.aggregateId, message.payload.getValue("turnId") as String)
}
