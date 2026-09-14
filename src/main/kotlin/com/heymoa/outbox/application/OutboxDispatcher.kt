package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

/**
 * 아웃박스 행 하나를 실제로 내보낸다. **이벤트 종류마다 하나씩** 있고 poller 는 이것들만 안다.
 *
 * [eventType] 은 도메인이 자기 enum 의 `name` 을 준다 -- 아웃박스는 이벤트 목록을 모른다.
 *
 * 브로커로 나가는 구현은 [MessageProducer] 를 쓴다. 브로커를 안 지나는 것(초대 메일은 SES 로
 * 바로 간다)은 자기 포트를 쓴다.
 *
 * 던지면 poller 가 `attempts` 를 올리고 다음 tick 에 다시 준다 -- 여기서 직접 재시도하지 않는다.
 */
interface OutboxDispatcher {
    val eventType: String

    fun dispatch(event: OutboxEvent)
}
