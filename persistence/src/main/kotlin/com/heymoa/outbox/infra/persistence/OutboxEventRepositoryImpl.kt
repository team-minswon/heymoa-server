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
    /**
     * id 가 없으면 새 행이다 -- 저장하고 알린다. **호출한 쪽 트랜잭션이 커밋돼야 받는 쪽이 움직인다**
     * (`@TransactionalEventListener`) -- 트랜잭션 밖에서 저장하면 알림이 버려지고 poller 가 보낸다.
     * id 가 있으면 집어 온 행의 발행·실패 표시를 반영하는 것이라 알리지 않는다(이미 알림을 받아 움직이는 중이다).
     * 반환값은 id 와 감사 시각이 채워진 모델이다.
     */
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
     * id 를 native 로 집고 엔티티를 다시 읽는다. `findAllById` 가 순서를 안 지켜 다시 정렬한다 --
     * 같은 `group_key` 의 메시지가 둘 이상 밀려 있으면 그 순서가 나가는 순서다.
     *
     * **`MANDATORY`** -- 트랜잭션 밖에서 부르면 `SKIP LOCKED` 가 잡은 잠금이 즉시 풀려
     * 두 인스턴스가 같은 행을 보낸다. 아무 오류 없이 조용히 깨지는 자리라 강제한다.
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
