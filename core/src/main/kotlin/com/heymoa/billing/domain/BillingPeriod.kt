package com.heymoa.billing.domain

import java.time.Instant
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 결제 기간 `[start, end)`. 끝 시각은 다음 기간의 시작이라 기간에 들지 않는다. */
data class BillingPeriod(val start: Instant, val end: Instant) {
    init {
        require(start < end) { "기간의 시작이 끝보다 앞서야 합니다: start=$start, end=$end" }
    }

    operator fun contains(at: Instant): Boolean = at >= start && at < end
}

/**
 * 월 결제 기준점. 첫 승인 시각의 [zone] 기준 일·시각이다.
 *
 * n 번째 기간의 시작은 원 기준일을 그 달 말일로 맞춘 날의 기준 시각이다 — 1/31 → 2/28(윤년 29) → 3/31 처럼 짧은 달에만 당겨지고
 * 다음 달에는 원 기준일로 돌아온다. 앞 기간의 끝에서 날짜를 더해 가지 않으므로 한 번 당겨진 날짜가 굳지 않는다.
 */
data class BillingAnchor(val dayOfMonth: Int, val localTime: LocalTime, val zone: ZoneId = SEOUL) {
    init {
        require(dayOfMonth in 1..31) { "기준일은 1..31 이어야 합니다: $dayOfMonth" }
    }

    fun startIn(month: YearMonth): Instant =
        month.atDay(minOf(dayOfMonth, month.lengthOfMonth())).atTime(localTime).atZone(zone).toInstant()

    fun periodStartingIn(month: YearMonth): BillingPeriod = BillingPeriod(startIn(month), startIn(month.plusMonths(1)))

    /** [period] 바로 다음 기간. 갱신은 예정 기간을 미리 고정하고 늦게 성공해도 밀지 않는다. */
    fun periodAfter(period: BillingPeriod): BillingPeriod = periodStartingIn(YearMonth.from(period.end.atZone(zone)))

    companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        /** 기준 시각은 초 단위로 자른다 — 첫 기간이 승인 시각을 포함하고(`[start, end)`) DB `time` 정밀도와 무관해진다. */
        fun of(approvedAt: Instant, zone: ZoneId = SEOUL): BillingAnchor {
            val local = approvedAt.truncatedTo(ChronoUnit.SECONDS).atZone(zone)
            return BillingAnchor(local.dayOfMonth, local.toLocalTime(), zone)
        }

        /** 첫 구매의 기간. 승인 시각이 속한 달의 기간이다. */
        fun firstPeriod(approvedAt: Instant, zone: ZoneId = SEOUL): BillingPeriod =
            of(approvedAt, zone).periodStartingIn(YearMonth.from(approvedAt.atZone(zone)))
    }
}
