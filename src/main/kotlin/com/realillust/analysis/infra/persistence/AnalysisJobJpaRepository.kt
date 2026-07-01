package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import jakarta.persistence.LockModeType
import jakarta.persistence.QueryHint
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.QueryHints
import java.time.Instant

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, Long> {
    fun findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAsc(
        status: AnalysisJobStatus,
        availableAt: Instant,
    ): List<AnalysisJob>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    fun findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAsc(
        status: AnalysisJobStatus,
        availableAt: Instant,
        pageable: Pageable,
    ): List<AnalysisJob>
}
