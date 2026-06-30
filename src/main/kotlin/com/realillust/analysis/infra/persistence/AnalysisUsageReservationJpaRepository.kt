package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface AnalysisUsageReservationJpaRepository : JpaRepository<AnalysisUsageReservation, Long> {
    fun findByAnalysisId(analysisId: Long): AnalysisUsageReservation?

    fun findByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
        status: AnalysisUsageReservationStatus,
        expiresAt: Instant,
    ): List<AnalysisUsageReservation>
}
