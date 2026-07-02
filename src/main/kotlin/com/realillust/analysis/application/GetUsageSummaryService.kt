package com.realillust.analysis.application

import com.realillust.analysis.application.dto.UsageSummaryResult
import com.realillust.organization.application.OrganizationAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

@Service
class GetUsageSummaryService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val analysisQueryDao: AnalysisQueryDao,
    private val quotaProperties: AnalysisQuotaProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: Long, organizationPublicId: String): UsageSummaryResult {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val periodStart = currentPeriodStart()
        val periodEnd = currentPeriodEnd()

        return analysisQueryDao.findUsageSummary(
            organizationId = organization.id,
            periodStart = periodStart,
            periodEnd = periodEnd,
        ) ?: UsageSummaryResult(
            periodStart = periodStart,
            periodEnd = periodEnd,
            limitCount = quotaProperties.freeMonthlyLimit,
            usedCount = 0,
            reservedCount = 0,
        )
    }

    private fun currentPeriodStart(): Instant = YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun currentPeriodEnd(): Instant =
        YearMonth.now(clock).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
}
