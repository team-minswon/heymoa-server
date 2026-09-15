package com.heymoa.outbox.application

/**
 * 큐에서 받은 봉투 하나를 처리한다. 큐마다 리스너가 하나이므로 **한 큐에 섞인 종류를
 * 받는 쪽이 가른다** -- SQS 는 종류로 배정해 주지 않는다.
 *
 * 던지면 **메시지를 안 지운다.** visibility 가 지나면 다시 배달되고 상한을 넘기면 DLQ 로 간다.
 */
interface MessageConsumer {
    /** [Destination] 의 값. */
    val destination: String

    val eventType: String

    fun consume(message: OutboxMessage)
}
