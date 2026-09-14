package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface OutboxEventJpaRepository : JpaRepository<OutboxEvent, String> {
    /**
     * **`SKIP LOCKED` 는 JPQL 에 없다.** 그것을 포기하면 발행하는 인스턴스 둘이 같은 행에
     * 줄을 서서 앞이 커밋할 때까지 뒤가 통째로 멈춘다.
     */
    @Query(
        value = """
            SELECT id FROM outbox_events
             WHERE published_at IS NULL
               AND created_at < :createdBefore
             ORDER BY created_at, id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun claimPendingIds(@Param("createdBefore") createdBefore: Instant, @Param("limit") limit: Int): List<String>

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from OutboxEvent m where m.publishedAt is not null and m.createdAt < :createdBefore")
    fun deletePublishedBefore(@Param("createdBefore") createdBefore: Instant): Int
}
