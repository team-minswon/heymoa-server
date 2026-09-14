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
 * @property destination **논리 큐 이름**이다. 실제 AWS 큐 이름으로 가는 매핑은 구현이 든다 --
 *   코드가 AWS 이름을 직접 알면 큐를 옮길 때 코드를 고치게 된다
 * @property message 보낼 봉투
 * @property groupKey 순서 단위. FIFO 의 `MessageGroupId` 이고 Standard 는 무시한다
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
 * 큐에 실리는 **봉투**. 한 큐에 이벤트 종류가 섞이므로 **받는 쪽이 가를 수 있어야 한다** --
 * SQS 는 종류로 배정해 주지 않고 폴링한 소비자가 다음 메시지를 가져갈 뿐이다.
 *
 * **식별자만 싣는 것이 계약이 없다는 뜻은 아니다.** 이 넷이 없으면 받는 쪽이 무엇을 처리할지도,
 * 이미 처리했는지도 모른다.
 *
 * @property eventId 아웃박스 행 `id`. **멱등 판정과 추적이 전부 이 값**이고 FIFO 의
 *   `MessageDeduplicationId` 로도 쓴다
 * @property eventType 받는 쪽이 이 값으로 가른다
 * @property aggregateId 처리 대상. 입력은 받는 쪽이 이 값으로 행을 다시 읽는다(claim-check)
 * @property payload 식별자만. **자격 증명·평문 토큰·본문은 절대 넣지 않는다** -- DLQ 와 로그에 남는다
 */
data class OutboxMessage(
    val eventId: Long,
    val eventType: String,
    val aggregateId: String,
    val payload: Map<String, Any?>,
)
