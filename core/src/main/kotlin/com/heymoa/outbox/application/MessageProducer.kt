package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

interface MessageProducer {
    fun send(command: ProduceMessageCommand)
}

data class ProduceMessageCommand(
    val destination: String,
    val message: OutboxMessage,
    /** FIFO 의 `MessageGroupId` 입니다. Standard 큐에는 싣지 않습니다. */
    val groupKey: String?,
) {
    companion object {
        fun of(destination: String, event: OutboxEvent) = ProduceMessageCommand(
            destination = destination,
            message = OutboxMessage(
                eventId = requireNotNull(event.id) { "저장되지 않은 아웃박스 행은 못 보냅니다." },
                eventType = event.eventType,
                aggregateId = event.aggregateId,
                payload = event.payload,
            ),
            groupKey = event.groupKey,
        )
    }
}

/** 큐에 실리는 봉투. 식별자만 싣습니다. Standard 큐라 중복 수신이 정상이고 받는 쪽이 가릅니다. */
data class OutboxMessage(
    val eventId: Long,
    val eventType: String,
    val aggregateId: String,
    val payload: Map<String, Any?>,
)
