package com.realillust.analysis.application

import com.realillust.analysis.domain.AnalysisUsageReservation
import java.time.Instant

interface AnalysisUsageReservationRepository {
    fun save(reservation: AnalysisUsageReservation): AnalysisUsageReservation
    fun findByAnalysisId(analysisId: Long): AnalysisUsageReservation?
    fun countActiveUnits(organizationId: Long, period: String): Int
    fun findExpiredReserved(now: Instant, limit: Int): List<AnalysisUsageReservation>
}
