package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.BillingReview
import com.heymoa.billing.application.BillingWatchCounts
import com.heymoa.billing.application.BillingWatchRepository
import com.heymoa.billing.application.OverdueCharge
import com.heymoa.billing.domain.BillingReviewKind
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/**
 * 결제 이상 감시의 집계(APP-1575). 한 번의 질의에 스칼라 부분 질의를 모은다. 밀린 일·수동 확인은 각 표의 부분 인덱스(due·lease·unsettled,
 * V20261112_2219 의 감시 인덱스)를 탄다. 불변식 감사의 승인 쪽은 효과 슬롯 부분 인덱스를, cycle·구독·환불 쪽과 상품 버전 종료는 상태로 거르는
 * 순차 읽기다 — 그 표들은 거래·공간 수만큼만 자라고 빈 표에서는 비용이 없다(EXPLAIN ANALYZE 0.06ms, 빈 DB).
 *
 * 수동 확인 대기 다섯의 조건은 [REVIEWS] 한 곳이다(APP-1576) — 감시 건수와 운영자 목록이 같은 질의를 읽어 두 벌로 갈라지지 않는다.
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
                stalledRemoteTransactions = rs.getLong("stalled_remote_transactions"),
                reviewAttempts = rs.getLong("review_attempts"),
                reviewRefunds = rs.getLong("review_refunds"),
                quarantinedTransactions = rs.getLong("quarantined_transactions"),
                keyDeletionReviews = rs.getLong("key_deletion_reviews"),
                unboundApprovals = rs.getLong("unbound_approvals"),
                paidCyclesWithoutApproval = rs.getLong("paid_cycles_without_approval"),
                activeWithoutGrant = rs.getLong("active_without_grant"),
                refundedWithActiveGrant = rs.getLong("refunded_with_active_grant"),
                policyEndedSubscriptions = rs.getLong("policy_ended"),
                unknownAttempts = rs.getLong("unknown_attempts"),
                unknownRefunds = rs.getLong("unknown_refunds"),
                oldestUnknownSince = rs.getTimestamp("oldest_unknown_at")?.toInstant(),
            )
        },
    )

    override fun flagOverdueCharges(dispatchedBefore: Instant, now: Instant): List<OverdueCharge> = jdbc.query(
        FLAG_OVERDUE,
        mapOf("before" to Timestamp.from(dispatchedBefore), "now" to Timestamp.from(now)),
    ) { rs, _ ->
        OverdueCharge(
            rs.getString("id"),
            rs.getString("workspace_id"),
            rs.getString("order_id"),
            rs.getString("error_code"),
        )
    }

    override fun findReviews(): List<BillingReview> =
        jdbc.query("SELECT * FROM ($REVIEWS) r ORDER BY created_at, id", emptyMap<String, Any>()) { rs, _ ->
            review(rs)
        }

    override fun findReview(kind: BillingReviewKind, id: String): BillingReview? = jdbc.query(
        "SELECT * FROM ($REVIEWS) r WHERE kind = :kind AND id = :id",
        mapOf("kind" to kind.name, "id" to id),
    ) { rs, _ -> review(rs) }.singleOrNull()

    private fun review(rs: ResultSet) = BillingReview(
        kind = BillingReviewKind.valueOf(rs.getString("kind")),
        id = rs.getString("id"),
        workspaceId = rs.getString("workspace_id"),
        subscriptionId = rs.getString("subscription_id"),
        orderId = rs.getString("order_id"),
        amountKrw = rs.getLong("amount_krw").takeUnless { rs.wasNull() },
        status = rs.getString("status"),
        reason = rs.getString("reason"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
    )

    private companion object {
        /** 「확인함」 감사 줄이 있는 대상은 뺀다(격리 거래·키 삭제만 받는다). */
        fun notAcknowledged(kind: BillingReviewKind, idColumn: String) =
            "NOT EXISTS (SELECT 1 FROM billing_operator_actions o WHERE o.target_kind = '${kind.name}' " +
                "AND o.target_id = $idColumn AND o.action = 'ACKNOWLEDGE')"

        val REVIEWS = """
            SELECT 'ATTEMPT' AS kind, a.id, s.workspace_id, a.subscription_id, a.order_id, a.amount_krw, a.status,
                   a.error_code AS reason, a.created_at
              FROM billing_payment_attempts a LEFT JOIN billing_subscriptions s ON s.id = a.subscription_id
             WHERE a.requires_manual_review
            UNION ALL
            SELECT 'REFUND', r.id, s.workspace_id, r.subscription_id, pa.order_id, r.amount_krw, r.status, r.error_code,
                   r.created_at
              FROM billing_refunds r LEFT JOIN billing_subscriptions s ON s.id = r.subscription_id
              LEFT JOIN billing_payment_attempts pa ON pa.id = r.payment_attempt_id
             WHERE r.requires_manual_review
            UNION ALL
            SELECT 'REMOTE_TRANSACTION', t.id, s.workspace_id, t.matched_subscription_id, t.order_id, t.amount, t.status,
                   coalesce(t.apply_code, t.reason), t.created_at
              FROM billing_remote_transactions t LEFT JOIN billing_subscriptions s ON s.id = t.matched_subscription_id
             WHERE t.status = 'QUARANTINED' AND ${notAcknowledged(BillingReviewKind.REMOTE_TRANSACTION, "t.id")}
            UNION ALL
            SELECT 'KEY_DELETION', m.id, s.workspace_id, m.subscription_id, NULL, NULL, m.status, NULL, m.created_at
              FROM billing_payment_methods m LEFT JOIN billing_subscriptions s ON s.id = m.subscription_id
             WHERE m.key_deletion_manual_review AND ${notAcknowledged(BillingReviewKind.KEY_DELETION, "m.id")}
        """.trimIndent()

        // 결과 TX 가 쥔 행(root → attempt 잠금)은 SKIP LOCKED 로 건너뛴다. 이 UPDATE 는 root 를 잠그지 않아 잠금 순서와 겹치지 않는다
        val FLAG_OVERDUE = """
            WITH picked AS (
              SELECT id FROM billing_payment_attempts
               WHERE status IN ('PROCESSING', 'UNKNOWN') AND first_dispatched_at <= :before AND NOT requires_manual_review
               ORDER BY id
                 FOR UPDATE SKIP LOCKED
            )
            UPDATE billing_payment_attempts a SET requires_manual_review = true, updated_at = :now
              FROM picked p
             WHERE a.id = p.id
            RETURNING a.id, a.order_id, a.error_code,
                      (SELECT s.workspace_id FROM billing_subscriptions s WHERE s.id = a.subscription_id) AS workspace_id
        """.trimIndent()

        val SQL = """
            WITH reviews AS ($REVIEWS)
            SELECT
              (SELECT count(*) FROM billing_payment_attempts
                WHERE (status IN ('PENDING', 'UNKNOWN') AND next_attempt_at < :stale)
                   OR (status = 'PROCESSING' AND lease_until < :stale)
                   -- 보낼 준비가 실패해 전송 기록 없이 되돌려진 시도는 복구가 다시 집어 리스가 늘 살아 있다. 집기가 바꾸지 않는 예정 시각으로 센다
                   OR (status = 'PROCESSING' AND first_dispatched_at IS NULL AND next_attempt_at < :stale)) AS stalled_attempts,
              (SELECT count(*) FROM billing_refunds
                WHERE (status IN ('PENDING', 'UNKNOWN') AND next_attempt_at < :stale)
                   OR (status = 'PROCESSING' AND lease_until < :stale)) AS stalled_refunds,
              (SELECT count(*) FROM billing_setups
                WHERE status = 'ISSUING' AND lease_until < :stale) AS stalled_setups,
              (SELECT count(*) FROM billing_remote_transactions
                WHERE created_at < :stale
                  AND (status IN ('RECEIVED', 'PENDING_APPLY')
                       OR (status = 'APPLYING' AND lease_until < :now))) AS stalled_remote_transactions,
              (SELECT count(*) FROM reviews WHERE kind = 'ATTEMPT') AS review_attempts,
              (SELECT count(*) FROM reviews WHERE kind = 'REFUND') AS review_refunds,
              (SELECT count(*) FROM reviews WHERE kind = 'REMOTE_TRANSACTION') AS quarantined_transactions,
              (SELECT count(*) FROM reviews WHERE kind = 'KEY_DELETION') AS key_deletion_reviews,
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
                                          OR (g.source_kind = 'RENEWAL_PENDING'
                                              AND EXISTS (SELECT 1 FROM billing_cycles c
                                                           WHERE c.subscription_id = s.id AND c.status = 'OPEN'
                                                             AND g.source_key = 'RENEWAL_PENDING:' || c.id))))) AS active_without_grant,
              (SELECT count(*) FROM billing_refunds r
                 JOIN billing_entitlement_grants g ON g.source_payment_attempt_id = r.payment_attempt_id
                WHERE r.status = 'SUCCEEDED' AND g.status = 'ACTIVE') AS refunded_with_active_grant,
              (SELECT count(*) FROM billing_subscriptions s
                WHERE s.status = 'ENDED' AND s.closed_reason = 'EXPIRED' AND s.updated_at >= :policyEndedSince
                  AND s.policy_version IS DISTINCT FROM :policyVersion) AS policy_ended,
              (SELECT count(*) FROM billing_payment_attempts WHERE status = 'UNKNOWN') AS unknown_attempts,
              (SELECT count(*) FROM billing_refunds WHERE status = 'UNKNOWN') AS unknown_refunds,
              (SELECT min(t) FROM (
                 SELECT coalesce(first_dispatched_at, created_at) AS t FROM billing_payment_attempts WHERE status = 'UNKNOWN'
                 UNION ALL
                 SELECT coalesce(first_dispatched_at, created_at) FROM billing_refunds WHERE status = 'UNKNOWN'
               ) u) AS oldest_unknown_at
        """.trimIndent()
    }
}
