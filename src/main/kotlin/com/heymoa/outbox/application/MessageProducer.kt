package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

/**
 * 아웃박스 행을 **브로커로** 내보내는 수단. SQS 일 수도 SNS 일 수도 있고, 그 경계가 여기
 * 하나여야 바꿀 때 구현 하나만 갈린다.
 *
 * 목적지를 정하는 것은 [OutboxDispatcher] 의 몫이다 -- 여기는 「어떻게 보내나」만 안다.
 * 브로커를 안 지나는 이벤트(초대 메일은 SES 로 바로 간다)는 이 경계를 지나지 않는다.
 */
interface MessageProducer {
    fun send(command: ProduceMessageCommand)
}

/**
 * @property destination **논리** 큐 이름(`outbound` · `media`). 실제 큐 이름은 설정이 소유한다
 * @property groupKey 순서 단위. FIFO 의 `MessageGroupId` 이고 Standard 큐에는 안 싣는다
 */
data class ProduceMessageCommand(val destination: String, val message: OutboxMessage, val groupKey: String?) {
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
 * 큐에 실리는 봉투. **식별자만 싣는다**(claim-check) -- 자격 증명은 절대 넣지 않는다.
 * DLQ 와 로그에 그대로 남는다.
 *
 * 넷이 다 필요하다. [eventType] 이 없으면 받는 쪽이 무엇을 처리할지 모르고, [eventId] 가
 * 없으면 이미 처리했는지를 모른다. Standard 큐라 **중복 수신이 정상**이다.
 */
data class OutboxMessage(
    val eventId: Long,
    val eventType: String,
    val aggregateId: String,
    val payload: Map<String, Any?>,
)
