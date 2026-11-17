package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.application.OutboxEventSaved
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class OutboxEventRepositoryImpl(
    private val jpa: OutboxEventJpaRepository,
    private val events: ApplicationEventPublisher,
) : OutboxEventRepository {
    /** 호출한 쪽 트랜잭션이 커밋돼야 받는 쪽이 움직입니다(`@TransactionalEventListener`). 트랜잭션 밖에서 저장하면 알림이 버려지고 poller 가 보냅니다. */
    override fun save(event: OutboxEvent): OutboxEvent {
        val id = event.id
        if (id != null) {
            val entity = requireNotNull(jpa.findByIdOrNull(id)) { "아웃박스 행이 없습니다: id=$id" }
            entity.reflect(event)
            return jpa.save(entity).toDomain()
        }
        val saved = jpa.save(OutboxEventEntity.from(event))
        events.publishEvent(OutboxEventSaved(requireNotNull(saved.id)))
        return saved.toDomain()
    }

    /**
     * `findAllById` 가 순서를 지키지 않아 다시 정렬합니다. `MANDATORY` 인 이유는 트랜잭션 밖에서 부르면 `SKIP LOCKED` 잠금이
     * 즉시 풀려 두 인스턴스가 같은 행을 보내기 때문입니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun claimPending(now: Instant, limit: Int): List<OutboxEvent> =
        jpa.findAllById(jpa.claimPendingIds(now, limit))
            .sortedWith(compareBy({ it.nextAttemptAt }, { it.id }))
            .map { it.toDomain() }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun claimPendingById(id: Long, now: Instant): OutboxEvent? =
        jpa.claimPendingId(id, now).firstOrNull()?.let { jpa.findByIdOrNull(it) }?.toDomain()

    override fun findOldestOverdueSince(now: Instant): Instant? = jpa.findOldestOverdueSince(now)

    override fun countFailedByEventType(): Map<String, Long> =
        jpa.countFailedByEventType().associate { it.eventType to it.amount }
}
