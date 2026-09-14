package com.heymoa.outbox.application

/**
 * 큐에서 받은 메시지 하나를 처리한다. **이벤트 종류마다 하나씩** 있다.
 *
 * 한 큐에 종류가 섞이므로 리스너는 큐마다 하나이고 [eventType] 으로 가른다 -- 종류별로
 * 리스너를 따로 두면 **어느 리스너가 어느 메시지를 받을지 보장되지 않는다.**
 *
 * **던지면 메시지를 안 지운다.** visibility 가 지나면 다시 배달되고, 재배달 상한을 넘기면
 * DLQ 로 간다. 여기서 직접 재시도하지 않는다.
 *
 * **중복 배달은 정상이다.** Standard 큐는 같은 메시지를 두 번 줄 수 있으므로 구현은 멱등해야
 * 한다 -- [OutboxMessage.eventId] 나 대상 행의 상태로 판정한다.
 */
interface MessageConsumer {
    /**
     * 어느 논리 큐에서 받나. **소비자가 하나도 없는 큐는 폴링하지 않는다** -- 안 읽을 큐에
     * long polling 을 걸어 둘 이유가 없다.
     */
    val destination: String

    val eventType: String

    fun consume(message: OutboxMessage)
}
