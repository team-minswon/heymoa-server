package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent
import java.time.Instant

interface OutboxEventRepository {
    fun save(event: OutboxEvent): OutboxEvent

    /** 보낼 차례가 된 것을 집습니다. 부르는 쪽이 트랜잭션을 열어야 잠금이 유지됩니다. */
    fun claimPending(now: Instant, limit: Int): List<OutboxEvent>

    /** 행 하나를 집습니다. 미룬 행·이미 나간 행·남이 쥔 행은 null 입니다. 부르는 쪽이 트랜잭션을 열어야 잠금이 유지됩니다. */
    fun claimPendingById(id: Long, now: Instant): OutboxEvent?

    fun findOldestOverdueSince(now: Instant): Instant?

    fun countFailedByEventType(): Map<String, Long>
}
