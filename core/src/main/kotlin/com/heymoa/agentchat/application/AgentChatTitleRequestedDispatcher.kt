package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

/** AI 제목 요청 행을 큐로 보낸다(APP-1431). ai 를 부르는 것은 api 모듈의 큐 소비자다 — 아웃박스 트랜잭션이 ai 응답을 기다리지 않게. */
@Component
class AgentChatTitleRequestedDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = AgentChatOutboxEvent.TITLE_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
