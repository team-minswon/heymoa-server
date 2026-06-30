package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, Long> {
    fun findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAsc(
        status: AnalysisJobStatus,
        availableAt: Instant,
    ): List<AnalysisJob>
}
