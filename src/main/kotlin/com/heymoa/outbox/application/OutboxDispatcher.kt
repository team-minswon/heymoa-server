package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventType

/**
 * 아웃박스 행 하나를 실제로 내보낸다. **이벤트 종류마다 하나씩** 있고 poller 는 이것들만 안다.
 *
 * 브로커로 나가는 구현은 [MessageProducer] 를 쓴다 -- 목적지와 본문을 여기서 정하고 보내는
 * 수단은 그쪽이 안다. 브로커를 안 지나는 것(초대 메일은 SES 로 바로 간다)은 자기 포트를 쓴다.
 *
 * 던지면 poller 가 `attempts` 를 올리고 다음 tick 에 다시 준다 -- 여기서 직접 재시도하지 않는다.
 */
interface OutboxDispatcher {
    val eventType: OutboxEventType

    fun dispatch(event: OutboxEvent)
}
