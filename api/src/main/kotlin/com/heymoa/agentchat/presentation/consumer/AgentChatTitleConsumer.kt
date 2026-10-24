package com.heymoa.agentchat.presentation.consumer

import com.heymoa.agentchat.application.ApplyAiAgentChatTitleService
import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component

/** 큐에서 받은 AI 제목 요청 봉투 하나(APP-1431). 봉투에는 대화·턴 id 만 있다. 던지면 큐가 재배달하고 3번이면 DLQ 로 간다. */
@Component
class AgentChatTitleConsumer(private val apply: ApplyAiAgentChatTitleService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = AgentChatOutboxEvent.TITLE_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        apply(message.aggregateId, message.payload.getValue("turnId") as String)
}
