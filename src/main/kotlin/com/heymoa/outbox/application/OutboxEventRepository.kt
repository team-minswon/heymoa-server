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

    /** 보낸 지 오래된 행을 지운다. **격리된 행은 안 지운다** -- 그 행이 곧 증거다. */
    fun deletePublishedBefore(createdBefore: Instant): Int
}
