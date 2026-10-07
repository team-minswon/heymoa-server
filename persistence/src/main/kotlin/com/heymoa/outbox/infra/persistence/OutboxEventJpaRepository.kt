package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface OutboxEventJpaRepository : JpaRepository<OutboxEvent, Long> {
    /**
     * **id 만 집으려고 native 다** (JPQL 도 `lock.timeout=-2` 힌트로 SKIP LOCKED 를 낸다 --
     * [com.heymoa.proposal.infra.persistence.TranscriptAnalysisRunJpaRepository]). SKIP LOCKED 를
     * 포기하면 발행하는 인스턴스 둘이 같은 행에 줄을 서서 앞이 커밋할 때까지 뒤가 통째로 멈춘다.
     */
    @Query(
        value = """
            SELECT id FROM outbox_events
             WHERE status = 'PENDING'
               AND next_attempt_at <= :now
             ORDER BY next_attempt_at, id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun claimPendingIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<Long>

    @Query(
        value = """
            SELECT id FROM outbox_events
             WHERE id = :id
               AND status = 'PENDING'
               AND next_attempt_at <= :now
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun claimPendingId(@Param("id") id: Long, @Param("now") now: Instant): List<Long>

    /** enum 을 리터럴로 둔다 -- SQL 에 `'PENDING'` 이 박혀야 부분 인덱스 `idx_outbox_events_pending` 을 탄다. */
    @Query(
        "SELECT MIN(e.createdAt) FROM OutboxEvent e WHERE e.status = com.heymoa.outbox.domain.OutboxEventStatus.PENDING",
    )
    fun findOldestPendingCreatedAt(): Instant?

    @Query(
        "SELECT e.eventType AS eventType, COUNT(e) AS amount FROM OutboxEvent e " +
            "WHERE e.status = com.heymoa.outbox.domain.OutboxEventStatus.FAILED GROUP BY e.eventType",
    )
    fun countFailedByEventType(): List<FailedCount>

    interface FailedCount {
        val eventType: String
        val amount: Long
    }
}
