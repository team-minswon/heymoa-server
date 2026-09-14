package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

/**
 * 아웃박스 행을 브로커로 내보내는 수단. 경계가 여기 하나여야 SQS 를 SNS 로 바꿀 때 구현
 * 하나만 갈린다.
 */
interface MessageProducer {
    fun send(command: ProduceMessageCommand)
}

data class ProduceMessageCommand(
    /** [Destination] 의 값. 실제 큐 이름은 설정이 소유한다. */
    val destination: String,
    val message: OutboxMessage,
    /** FIFO 의 `MessageGroupId`. Standard 큐에는 안 싣는다. */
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

/**
 * 큐에 실리는 봉투. **식별자만 싣는다**(claim-check) -- 본문은 DLQ 보존 기간과 로그에 남는다.
 *
 * [eventId] 가 있어야 받는 쪽이 이미 처리했는지를 안다. Standard 큐라 중복 수신이 정상이다.
 */
data class OutboxMessage(
    val eventId: Long,
    val eventType: String,
    val aggregateId: String,
    val payload: Map<String, Any?>,
)
