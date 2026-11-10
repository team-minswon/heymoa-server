package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

/** 에이전트 대화가 큐로 넘기는 아웃박스 이벤트. */
@Component
class AgentChatOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // AI 제목 요청(APP-1431). ai 를 부르는 것은 api 모듈의 큐 소비자다 — 아웃박스 트랜잭션이 ai 응답을 기다리지 않게
        AgentChatOutboxEvent.TITLE_REQUESTED.name to Destination.OUTBOUND,
    )
