package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class OutboxEventRepositoryImpl(private val jpa: OutboxEventJpaRepository) : OutboxEventRepository {
    override fun save(event: OutboxEvent): OutboxEvent = jpa.save(event)

    /**
     * id 를 native 로 집고 엔티티를 다시 읽는다. `findAllById` 가 순서를 안 지켜 다시 정렬한다 --
     * 같은 `group_key` 의 메시지가 둘 이상 밀려 있으면 그 순서가 나가는 순서다.
     *
     * **`MANDATORY`** -- 트랜잭션 밖에서 부르면 `SKIP LOCKED` 가 잡은 잠금이 즉시 풀려
     * 두 인스턴스가 같은 행을 보낸다. 아무 오류 없이 조용히 깨지는 자리라 강제한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun claimPending(now: Instant, limit: Int): List<OutboxEvent> =
        jpa.findAllById(jpa.claimPendingIds(now, limit)).sortedWith(compareBy({ it.nextAttemptAt }, { it.id }))

    @Transactional
    override fun deletePublishedBefore(createdBefore: Instant): Int = jpa.deletePublishedBefore(createdBefore)
}
