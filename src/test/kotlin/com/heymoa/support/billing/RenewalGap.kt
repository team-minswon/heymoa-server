package com.heymoa.support.billing

import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Subscription
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.YearMonth

/**
 * 방금 산 구독의 지금 기간을 「[ago] 전에 끝난 지난달 기간」으로 바꾼다(root 와 PAID 지급을 함께). 기준점은 그대로라 다음 기간(갱신 예정 기간)은
 * 끝 시각에 이어진다. [ago] 가 0 이면 끝이 이번 달 기준 시각(승인 시각, 몇 초 전)이고, 0 이 아니면 다음 기간과
 * 이어지지 않으니 갱신을 열지 않는 시험에만 쓴다. 첫 승인 시각은 시험 시계라 원하는 날로 만들 수 없어 행을 고친다.
 */
fun JdbcTemplate.endPaidPeriod(root: Subscription, ago: Duration = Duration.ZERO): BillingPeriod {
    val anchor = requireNotNull(root.anchor)
    val thisMonth = YearMonth.from(Instant.now().atZone(anchor.zone))
    val period = BillingPeriod(anchor.startIn(thisMonth.minusMonths(1)) - ago, anchor.startIn(thisMonth) - ago)
    check(period.end <= Instant.now()) { "기간 끝이 아직 오지 않았습니다: ${period.end}" }
    update(
        "UPDATE billing_subscriptions SET current_period_start = ?, current_period_end = ? WHERE id = ?",
        Timestamp.from(period.start),
        Timestamp.from(period.end),
        root.id,
    )
    update(
        "UPDATE billing_entitlement_grants SET starts_at = ?, ends_at = ? WHERE subscription_id = ? AND source_kind = 'PAID'",
        Timestamp.from(period.start),
        Timestamp.from(period.end),
        root.id,
    )
    return period
}
