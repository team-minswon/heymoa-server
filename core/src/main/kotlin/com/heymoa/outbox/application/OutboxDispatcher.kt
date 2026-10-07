package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

/**
 * 아웃박스 행 하나를 실제로 내보낸다. **이벤트 종류마다 하나씩** 있고 poller 는 이것들만 안다.
 *
 * [eventType] 은 도메인이 자기 enum 의 `name` 을 준다 -- 아웃박스는 이벤트 목록을 모른다.
 *
 * 던지면 poller 가 재시도 횟수를 올리고 다음 tick 에 다시 준다 -- 여기서 재시도하지 않는다.
 */
interface OutboxDispatcher {
    val eventType: String

    fun dispatch(event: OutboxEvent)
}
