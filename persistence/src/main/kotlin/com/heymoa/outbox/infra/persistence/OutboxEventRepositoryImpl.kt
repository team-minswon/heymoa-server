package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.application.OutboxEventSaved
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class OutboxEventRepositoryImpl(
    private val jpa: OutboxEventJpaRepository,
    private val events: ApplicationEventPublisher,
) : OutboxEventRepository {
    /**
     * 저장한 행을 알린다. **호출한 쪽 트랜잭션이 커밋돼야 받는 쪽이 움직인다**
     * (`@TransactionalEventListener`) -- 트랜잭션 밖에서 저장하면 알림이 버려지고 poller 가 보낸다.
     */
    override fun save(event: OutboxEvent): OutboxEvent = jpa.save(event).also {
        events.publishEvent(OutboxEventSaved(requireNotNull(it.id)))
    }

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

    @Transactional(propagation = Propagation.MANDATORY)
    override fun claimPendingById(id: Long, now: Instant): OutboxEvent? =
        jpa.claimPendingId(id, now).firstOrNull()?.let { jpa.findById(it).orElse(null) }

    override fun findOldestPendingCreatedAt(): Instant? = jpa.findOldestPendingCreatedAt()

    override fun countFailedByEventType(): Map<String, Long> =
        jpa.countFailedByEventType().associate { it.eventType to it.amount }
}
