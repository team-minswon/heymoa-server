package com.heymoa.outbox.application

/**
 * 큐에서 받은 봉투 하나를 처리한다. **이벤트 종류마다 하나씩** 있다.
 *
 * 큐 하나에 여러 종류가 섞이므로 받는 쪽이 종류를 가려야 한다. **SQS 는 종류로 배정해 주지
 * 않는다** -- 폴링하는 소비자가 다음 메시지를 가져갈 뿐이다. 그래서 큐마다 리스너는 하나이고
 * 그 안에서 [eventType] 으로 고른다.
 *
 * 던지면 **메시지를 안 지운다.** visibility 가 지나면 다시 배달되고, 상한을 넘기면 DLQ 로 간다.
 */
interface MessageConsumer {
    /** 논리 큐 이름. [com.heymoa.outbox.infra.sqs.SqsProperties.queues] 의 키다. */
    val destination: String

    val eventType: String

    fun consume(message: OutboxMessage)
}
