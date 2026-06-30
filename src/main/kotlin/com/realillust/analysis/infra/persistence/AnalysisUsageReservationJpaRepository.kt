package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface AnalysisUsageReservationJpaRepository : JpaRepository<AnalysisUsageReservation, Long> {
    fun findByAnalysisId(analysisId: Long): AnalysisUsageReservation?

    @Query(
        """
        select coalesce(sum(r.units), 0)
        from AnalysisUsageReservation r
        where r.organizationId = :organizationId
          and r.period = :period
          and r.status in :statuses
        """,
    )
    fun countUnitsByOrganizationPeriodAndStatuses(
        @Param("organizationId") organizationId: Long,
        @Param("period") period: String,
        @Param("statuses") statuses: Collection<AnalysisUsageReservationStatus>,
    ): Long

    fun findByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
        status: AnalysisUsageReservationStatus,
        expiresAt: Instant,
    ): List<AnalysisUsageReservation>
}
