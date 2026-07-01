package com.realillust.analysis.application

import com.realillust.analysis.application.dto.UsageReservationGrant
import com.realillust.analysis.application.exception.QuotaExceededException
import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.domain.PlanCode
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

@Component
class AnalysisUsageHandler(
    private val reservationRepository: AnalysisUsageReservationRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val entitlementRepository: OrganizationEntitlementRepository,
    private val properties: AnalysisQuotaProperties,
    private val clock: Clock,
) {
    @Transactional
    fun reserveCapacity(organizationId: Long, units: Int = DEFAULT_UNITS): UsageReservationGrant {
        val usagePeriod = findOrCreateCurrentUsagePeriod(organizationId)
        if (!usagePeriodRepository.reserve(usagePeriod.id, units)) {
            throw QuotaExceededException()
        }
        return UsageReservationGrant(
            organizationId = organizationId,
            usagePeriodId = usagePeriod.id,
            units = units,
        )
    }

    @Transactional
    fun createReservation(grant: UsageReservationGrant, analysisId: Long): AnalysisUsageReservation {
        val now = Instant.now(clock)
        return reservationRepository.save(
            AnalysisUsageReservation(
                analysisId = analysisId,
                usagePeriodId = grant.usagePeriodId,
                organizationId = grant.organizationId,
                units = grant.units,
                status = AnalysisUsageReservationStatus.RESERVED,
                reservedAt = now,
                expiresAt = now.plus(properties.reservationTtl),
            ),
        )
    }

    @Transactional
    fun commit(analysisId: Long): Boolean {
        val reservation = requireReservation(analysisId)
        if (reservation.status != AnalysisUsageReservationStatus.RESERVED) {
            return false
        }
        if (!usagePeriodRepository.commitReserved(reservation.usagePeriodId, reservation.units)) {
            return false
        }
        return reservation.commit(Instant.now(clock))
    }

    @Transactional
    fun release(analysisId: Long): Boolean {
        val reservation = requireReservation(analysisId)
        if (reservation.status != AnalysisUsageReservationStatus.RESERVED) {
            return false
        }
        if (!usagePeriodRepository.releaseReserved(reservation.usagePeriodId, reservation.units)) {
            return false
        }
        return reservation.release(Instant.now(clock))
    }

    @Transactional
    fun expire(analysisId: Long): Boolean {
        val reservation = requireReservation(analysisId)
        if (reservation.status != AnalysisUsageReservationStatus.RESERVED) {
            return false
        }
        if (!usagePeriodRepository.releaseReserved(reservation.usagePeriodId, reservation.units)) {
            return false
        }
        return reservation.expire(Instant.now(clock))
    }

    @Transactional
    fun expireStaleReservations(limit: Int): Int {
        val now = Instant.now(clock)
        return reservationRepository.findExpiredReserved(now, limit).count { expire(it.analysisId) }
    }

    private fun requireReservation(analysisId: Long): AnalysisUsageReservation =
        reservationRepository.findByAnalysisId(analysisId)
            ?: throw QuotaExceededException("Analysis usage reservation is missing.")

    private fun findOrCreateCurrentUsagePeriod(organizationId: Long): UsagePeriod {
        val yearMonth = YearMonth.now(clock)
        val periodStart = yearMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        val periodEnd = yearMonth.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        return usagePeriodRepository.findByOrganizationIdAndPeriod(organizationId, periodStart, periodEnd)
            ?: createUsagePeriod(organizationId, periodStart, periodEnd)
    }

    private fun createUsagePeriod(organizationId: Long, periodStart: Instant, periodEnd: Instant): UsagePeriod {
        val usagePeriod = UsagePeriod(
            organizationId = organizationId,
            periodStart = periodStart,
            periodEnd = periodEnd,
            limitCount = monthlyLimit(organizationId),
        )
        usagePeriodRepository.insertIfAbsent(usagePeriod)
        return usagePeriodRepository.findByOrganizationIdAndPeriod(organizationId, periodStart, periodEnd)
            ?: usagePeriodRepository.save(usagePeriod)
    }

    private fun monthlyLimit(organizationId: Long): Int {
        val entitlement = entitlementRepository.findByOrganizationId(organizationId)
            ?: throw QuotaExceededException("Organization entitlement is missing.")
        return when (entitlement.planCode) {
            PlanCode.FREE -> properties.freeMonthlyLimit
        }
    }

    companion object {
        private const val DEFAULT_UNITS = 1
    }
}
