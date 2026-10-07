package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent
import java.time.Instant

interface OutboxEventRepository {
    fun save(event: OutboxEvent): OutboxEvent

    /**
     * 보낼 차례가 된 것을 집는다. **부르는 쪽이 트랜잭션을 열어야** 잠금이 유지된다.
     *
     * `PENDING` 이면서 [now] 가 `nextAttemptAt` 을 지난 것만이다 -- 격리된 것과 백오프
     * 중인 것은 안 걸린다.
     */
    fun claimPending(now: Instant, limit: Int): List<OutboxEvent>

    /**
     * 행 하나를 집는다. [claimPending] 과 같은 조건이라 **미룬 행과 이미 나간 행, 남이 쥔 행은
     * `null`** 이다. 부르는 쪽이 트랜잭션을 열어야 잠금이 유지된다.
     */
    fun claimPendingById(id: Long, now: Instant): OutboxEvent?

    /** 아직 안 나간(`PENDING`) 행 중 가장 이른 생성 시각. 백오프 중인 것도 든다 -- 안 나간 것은 안 나간 것이다. */
    fun findOldestPendingCreatedAt(): Instant?

    fun countFailedByEventType(): Map<String, Long>
}
