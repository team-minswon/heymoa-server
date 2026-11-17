package com.heymoa.billing.domain

import java.time.Instant
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class BillingPeriod(val start: Instant, val end: Instant) {
    init {
        require(start < end) { "기간의 시작이 끝보다 앞서야 합니다: start=$start, end=$end" }
    }

    operator fun contains(at: Instant): Boolean = at >= start && at < end
}

data class BillingAnchor(val dayOfMonth: Int, val localTime: LocalTime, val zone: ZoneId = SEOUL) {
    init {
        require(dayOfMonth in 1..31) { "기준일은 1..31 이어야 합니다: $dayOfMonth" }
    }

    fun startIn(month: YearMonth): Instant =
        month.atDay(minOf(dayOfMonth, month.lengthOfMonth())).atTime(localTime).atZone(zone).toInstant()

    fun periodStartingIn(month: YearMonth): BillingPeriod = BillingPeriod(startIn(month), startIn(month.plusMonths(1)))

    fun periodAfter(period: BillingPeriod): BillingPeriod = periodStartingIn(YearMonth.from(period.end.atZone(zone)))

    companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        fun of(approvedAt: Instant, zone: ZoneId = SEOUL): BillingAnchor {
            val local = approvedAt.truncatedTo(ChronoUnit.SECONDS).atZone(zone)
            return BillingAnchor(local.dayOfMonth, local.toLocalTime(), zone)
        }

        fun firstPeriod(approvedAt: Instant, zone: ZoneId = SEOUL): BillingPeriod =
            of(approvedAt, zone).periodStartingIn(YearMonth.from(approvedAt.atZone(zone)))
    }
}
