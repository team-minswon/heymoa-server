package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.domain.ContextOutboxEvent
import jakarta.persistence.LockModeType
import jakarta.persistence.QueryHint
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.jpa.repository.QueryHints

interface ContextOutboxEventJpaRepository : JpaRepository<ContextOutboxEvent, String> {
    /** lock.timeout -2 는 Hibernate 의 SKIP LOCKED 다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query(
        "select e from ContextOutboxEvent e where e.publishedAt is null and e.failedAt is null order by e.createdAt, e.id",
    )
    fun findPending(pageable: Pageable): List<ContextOutboxEvent>
}
