package com.heymoa.outbox.application

/**
 * 아웃박스 행을 **브로커로** 내보내는 수단. SQS 일 수도 SNS 일 수도 있고, 그 경계가 여기
 * 하나여야 바꿀 때 구현 하나만 갈린다.
 *
 * 목적지와 본문을 정하는 것은 [OutboxDispatcher] 의 몫이다 -- 여기는 「어떻게 보내나」만 안다.
 * 브로커를 안 지나는 이벤트(초대 메일은 SES 로 바로 간다)는 이 경계를 지나지 않는다.
 *
 * 구현은 PRO-47-I03 이 낸다.
 */
interface MessageProducer {
    fun send(command: ProduceMessageCommand)
}

/**
 * @property destination 큐·토픽 이름. `event_type` 에서 이 값으로 가는 매핑은 부르는 쪽에 있다
 * @property body 식별자만 싣는다(claim-check). 자격 증명은 절대 넣지 않는다 -- DLQ 와 로그에 남는다
 * @property groupKey 순서 단위. FIFO 의 `MessageGroupId` 이고, 순서를 안 지키는 수단은 무시한다
 * @property deduplicationKey 아웃박스 행의 `id`. 보내고 표시하기 전에 죽어 다시 보내도 같은 값이라 걸러진다
 */
data class ProduceMessageCommand(
    val destination: String,
    val body: String,
    val groupKey: String?,
    val deduplicationKey: String,
)
