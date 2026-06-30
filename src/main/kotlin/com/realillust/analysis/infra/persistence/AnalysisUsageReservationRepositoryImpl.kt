package com.realillust.analysis.infra.persistence

import com.realillust.analysis.application.AnalysisUsageReservationRepository
import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AnalysisUsageReservationRepositoryImpl(
    private val analysisUsageReservationJpaRepository: AnalysisUsageReservationJpaRepository,
) : AnalysisUsageReservationRepository {
    override fun save(reservation: AnalysisUsageReservation): AnalysisUsageReservation =
        analysisUsageReservationJpaRepository.save(reservation)

    override fun findByAnalysisId(analysisId: Long): AnalysisUsageReservation? =
        analysisUsageReservationJpaRepository.findByAnalysisId(analysisId)

    override fun countActiveUnits(organizationId: Long, period: String): Int =
        analysisUsageReservationJpaRepository.countUnitsByOrganizationPeriodAndStatuses(
            organizationId = organizationId,
            period = period,
            statuses = listOf(
                AnalysisUsageReservationStatus.RESERVED,
                AnalysisUsageReservationStatus.COMMITTED,
            ),
        ).toInt()

    override fun findExpiredReserved(now: Instant, limit: Int): List<AnalysisUsageReservation> =
        analysisUsageReservationJpaRepository
            .findByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                AnalysisUsageReservationStatus.RESERVED,
                now,
            ).take(limit)
}
