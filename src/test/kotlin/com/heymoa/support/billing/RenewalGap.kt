package com.heymoa.support.billing

import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Subscription
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.YearMonth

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
