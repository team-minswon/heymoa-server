package com.realillust.analysis.application

import com.realillust.analysis.domain.UsagePeriod
import java.time.Instant

interface UsagePeriodRepository {
    fun save(usagePeriod: UsagePeriod): UsagePeriod
    fun insertIfAbsent(usagePeriod: UsagePeriod)
    fun findByOrganizationIdAndPeriod(organizationId: Long, periodStart: Instant, periodEnd: Instant): UsagePeriod?
    fun reserve(usagePeriodId: Long, units: Int): Boolean
    fun commitReserved(usagePeriodId: Long, units: Int): Boolean
    fun releaseReserved(usagePeriodId: Long, units: Int): Boolean
}
