package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisUsageReservationRepository
import com.heymoa.analysis.domain.AnalysisUsageReservation
import com.heymoa.analysis.domain.AnalysisUsageReservationStatus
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

    override fun findExpiredReserved(now: Instant, limit: Int): List<AnalysisUsageReservation> =
        analysisUsageReservationJpaRepository
            .findByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                AnalysisUsageReservationStatus.RESERVED,
                now,
            ).take(limit)
}
