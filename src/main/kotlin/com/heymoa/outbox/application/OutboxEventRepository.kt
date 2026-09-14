package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent
import java.time.Instant

interface OutboxEventRepository {
    fun save(message: OutboxEvent): OutboxEvent

    /**
     * 아직 안 보낸 메시지를 집는다. **부르는 쪽이 트랜잭션을 열어야** 잠금이 유지된다.
     *
     * [createdBefore] 가 유예다 -- 갓 만들어진 행을 건너뛸 때 쓴다.
     */
    fun claimPending(createdBefore: Instant, limit: Int): List<OutboxEvent>

    /** 보낸 지 오래된 행을 지운다. 안 지우면 표가 무한히 자란다. */
    fun deletePublishedBefore(createdBefore: Instant): Int
}
