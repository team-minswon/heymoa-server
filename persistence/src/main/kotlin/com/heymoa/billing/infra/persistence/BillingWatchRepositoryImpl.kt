package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.BillingWatchCounts
import com.heymoa.billing.application.BillingWatchRepository
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/**
 * 결제 이상 감시의 집계(APP-1575). 한 번의 질의에 스칼라 부분 질의를 모은다. 밀린 일·수동 확인은 각 표의 부분 인덱스(due·lease·unsettled,
 * V20261111_2300 의 감시 인덱스)를 탄다. 불변식 감사의 승인 쪽은 효과 슬롯 부분 인덱스를, cycle·구독·환불 쪽과 상품 버전 종료는 상태로 거르는
 * 순차 읽기다 — 그 표들은 거래·공간 수만큼만 자라고 빈 표에서는 비용이 없다(EXPLAIN ANALYZE 0.06ms, 빈 DB).
 */
@Repository
class BillingWatchRepositoryImpl(private val jdbc: NamedParameterJdbcTemplate) : BillingWatchRepository {
    override fun count(
        now: Instant,
        staleBefore: Instant,
        policyEndedSince: Instant,
        policyVersion: String,
    ): BillingWatchCounts = requireNotNull(
        jdbc.queryForObject(
            SQL,
            mapOf(
                "now" to Timestamp.from(now),
                "stale" to Timestamp.from(staleBefore),
                "policyEndedSince" to Timestamp.from(policyEndedSince),
                "policyVersion" to policyVersion,
            ),
        ) { rs, _ ->
            BillingWatchCounts(
                stalledAttempts = rs.getLong("stalled_attempts"),
                stalledRefunds = rs.getLong("stalled_refunds"),
                stalledSetups = rs.getLong("stalled_setups"),
                reviewAttempts = rs.getLong("review_attempts"),
                reviewRefunds = rs.getLong("review_refunds"),
                unrecoverableSetups = rs.getLong("unrecoverable_setups"),
                quarantinedTransactions = rs.getLong("quarantined_transactions"),
                keyDeletionReviews = rs.getLong("key_deletion_reviews"),
                unboundApprovals = rs.getLong("unbound_approvals"),
                paidCyclesWithoutApproval = rs.getLong("paid_cycles_without_approval"),
                activeWithoutGrant = rs.getLong("active_without_grant"),
                refundedWithActiveGrant = rs.getLong("refunded_with_active_grant"),
                policyEndedSubscriptions = rs.getLong("policy_ended"),
            )
        },
    )

    private companion object {
        val SQL = """
            SELECT
              (SELECT count(*) FROM billing_payment_attempts
                WHERE (status IN ('PENDING', 'UNKNOWN') AND next_attempt_at < :stale)
                   OR (status = 'PROCESSING' AND lease_until < :stale)) AS stalled_attempts,
              (SELECT count(*) FROM billing_refunds
                WHERE (status IN ('PENDING', 'UNKNOWN') AND next_attempt_at < :stale)
                   OR (status = 'PROCESSING' AND lease_until < :stale)) AS stalled_refunds,
              (SELECT count(*) FROM billing_setups
                WHERE (status = 'ISSUING' AND lease_until IS NULL AND next_attempt_at < :stale)
                   OR (status = 'ISSUE_UNKNOWN' AND next_attempt_at < :stale AND (lease_until IS NULL OR lease_until < :stale))
                   OR (status IN ('ISSUING', 'ISSUE_UNKNOWN') AND lease_until < :stale)) AS stalled_setups,
              (SELECT count(*) FROM billing_payment_attempts WHERE requires_manual_review) AS review_attempts,
              (SELECT count(*) FROM billing_refunds WHERE requires_manual_review) AS review_refunds,
              (SELECT count(*) FROM billing_setups WHERE status = 'ISSUE_UNRECOVERABLE') AS unrecoverable_setups,
              (SELECT count(*) FROM billing_remote_transactions WHERE status = 'QUARANTINED') AS quarantined_transactions,
              (SELECT count(*) FROM billing_payment_methods WHERE key_deletion_manual_review) AS key_deletion_reviews,
              (SELECT count(*) FROM billing_payment_attempts a
                WHERE a.status = 'SUCCEEDED' AND NOT a.requires_manual_review
                  AND NOT EXISTS (SELECT 1 FROM billing_entitlement_grants g WHERE g.source_payment_attempt_id = a.id)
                  AND NOT EXISTS (SELECT 1 FROM billing_refunds r
                                   WHERE r.payment_attempt_id = a.id AND r.status <> 'FAILED')) AS unbound_approvals,
              (SELECT count(*) FROM billing_cycles c
                WHERE c.status = 'PAID'
                  AND NOT EXISTS (SELECT 1 FROM billing_payment_attempts a
                                   WHERE a.cycle_id = c.id AND a.status = 'SUCCEEDED')) AS paid_cycles_without_approval,
              (SELECT count(*) FROM billing_subscriptions s
                WHERE s.status = 'ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM billing_entitlement_grants g
                                   WHERE g.subscription_id = s.id AND g.status = 'ACTIVE' AND g.starts_at <= :now
                                     AND ((g.source_kind = 'PAID' AND g.ends_at > :stale)
                                          OR (g.source_kind = 'GRACE'
                                              AND EXISTS (SELECT 1 FROM billing_cycles c
                                                           WHERE c.subscription_id = s.id AND c.status = 'OPEN'
                                                             AND g.source_key = 'GRACE:' || c.id))))) AS active_without_grant,
              (SELECT count(*) FROM billing_refunds r
                 JOIN billing_entitlement_grants g ON g.source_payment_attempt_id = r.payment_attempt_id
                WHERE r.status = 'SUCCEEDED' AND g.status = 'ACTIVE') AS refunded_with_active_grant,
              (SELECT count(*) FROM billing_subscriptions s
                WHERE s.status = 'ENDED' AND s.closed_reason = 'EXPIRED' AND s.updated_at >= :policyEndedSince
                  AND s.policy_version IS DISTINCT FROM :policyVersion) AS policy_ended
        """.trimIndent()
    }
}
