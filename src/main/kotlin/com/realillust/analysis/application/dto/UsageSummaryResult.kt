package com.realillust.analysis.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class UsageSummaryResult @QueryProjection constructor(
    val periodStart: Instant,
    val periodEnd: Instant,
    val limitCount: Int,
    val usedCount: Int,
    val reservedCount: Int,
) {
    val remainingCount: Int get() = (limitCount - usedCount - reservedCount).coerceAtLeast(0)
}
