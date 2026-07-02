package com.realillust.analysis.presentation.api.dto

import com.realillust.analysis.application.dto.UsageSummaryResult
import java.time.Instant

data class UsageSummaryResponse(
    val periodStart: Instant,
    val periodEnd: Instant,
    val limitCount: Int,
    val usedCount: Int,
    val reservedCount: Int,
    val remainingCount: Int,
) {
    companion object {
        fun from(result: UsageSummaryResult): UsageSummaryResponse = UsageSummaryResponse(
            periodStart = result.periodStart,
            periodEnd = result.periodEnd,
            limitCount = result.limitCount,
            usedCount = result.usedCount,
            reservedCount = result.reservedCount,
            remainingCount = result.remainingCount,
        )
    }
}
