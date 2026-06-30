package com.realillust.analysis.application

import com.realillust.analysis.application.exception.QuotaExceededException
import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.domain.PlanCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.YearMonth

@Service
class AnalysisUsageService(
    private val reservationRepository: AnalysisUsageReservationRepository,
    private val entitlementRepository: OrganizationEntitlementRepository,
    private val properties: AnalysisQuotaProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun assertCapacity(organizationId: Long) {
        val activeUnits = reservationRepository.countActiveUnits(organizationId, currentPeriod())
        if (activeUnits >= monthlyLimit(organizationId)) {
            throw QuotaExceededException()
        }
    }

    @Transactional
    fun reserve(organizationId: Long, analysisId: Long): AnalysisUsageReservation {
        assertCapacity(organizationId)

        val now = Instant.now(clock)
        return reservationRepository.save(
            AnalysisUsageReservation(
                analysisId = analysisId,
                organizationId = organizationId,
                period = currentPeriod(),
                units = 1,
                status = AnalysisUsageReservationStatus.RESERVED,
                reservedAt = now,
                expiresAt = now.plus(properties.reservationTtl),
            ),
        )
    }

    @Transactional
    fun commit(analysisId: Long) {
        val reservation = requireReservation(analysisId)
        reservation.commit(Instant.now(clock))
    }

    @Transactional
    fun release(analysisId: Long) {
        val reservation = requireReservation(analysisId)
        reservation.release(Instant.now(clock))
    }

    @Transactional
    fun expire(analysisId: Long) {
        val reservation = requireReservation(analysisId)
        reservation.expire(Instant.now(clock))
    }

    @Transactional
    fun expireStaleReservations(limit: Int): Int {
        val now = Instant.now(clock)
        return reservationRepository.findExpiredReserved(now, limit).onEach { it.expire(now) }.size
    }

    private fun requireReservation(analysisId: Long): AnalysisUsageReservation =
        reservationRepository.findByAnalysisId(analysisId)
            ?: throw QuotaExceededException("Analysis usage reservation is missing.")

    private fun currentPeriod(): String = YearMonth.now(clock).toString()

    private fun monthlyLimit(organizationId: Long): Int {
        val entitlement = entitlementRepository.findByOrganizationId(organizationId)
            ?: throw QuotaExceededException("Organization entitlement is missing.")
        return when (entitlement.planCode) {
            PlanCode.FREE -> properties.freeMonthlyLimit
        }
    }
}
