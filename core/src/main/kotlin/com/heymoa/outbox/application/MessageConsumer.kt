package com.heymoa.outbox.application

/** SQS 는 종류로 배정해 주지 않아 한 큐에 섞인 종류를 받는 쪽이 가릅니다. 던지면 메시지를 지우지 않아 재배달되고 끝내 DLQ 로 갑니다. */
interface MessageConsumer {
    val destination: String

    val eventType: String

    fun consume(message: OutboxMessage)
}
