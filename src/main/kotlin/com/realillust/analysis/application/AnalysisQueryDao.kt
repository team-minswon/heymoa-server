package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.analysis.application.dto.UsageSummaryResult
import java.time.Instant

interface AnalysisQueryDao {
    fun findAnalysisListItems(
        organizationId: Long,
        filter: AnalysisListFilter,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<AnalysisListItemResult>

    fun findUsageSummary(
        organizationId: Long,
        periodStart: Instant,
        periodEnd: Instant,
    ): UsageSummaryResult?
}
