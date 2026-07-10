package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisUsageReservation
import java.time.Instant

interface AnalysisUsageReservationRepository {
    fun save(reservation: AnalysisUsageReservation): AnalysisUsageReservation
    fun findByAnalysisId(analysisId: Long): AnalysisUsageReservation?
    fun findExpiredReserved(now: Instant, limit: Int): List<AnalysisUsageReservation>
}
