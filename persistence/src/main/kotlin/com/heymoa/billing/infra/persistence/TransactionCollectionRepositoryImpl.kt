package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.ApplyClaim
import com.heymoa.billing.application.ApplyOutcome
import com.heymoa.billing.application.AttemptLink
import com.heymoa.billing.application.Classification
import com.heymoa.billing.application.ListGapCandidate
import com.heymoa.billing.application.StagedTransaction
import com.heymoa.billing.application.TransactionCollectionRepository
import com.heymoa.billing.domain.ListGapKind
import com.heymoa.billing.domain.ListGapOutcome
import com.heymoa.billing.domain.ListGapReason
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.domain.SERVICE_ZONE
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate

/**
 * 거래 수집 저장소(APP-1561). staging 표는 조건부 갱신·`ON CONFLICT`·`SKIP LOCKED` 만으로 쓰여 엔티티 없이 JDBC 로 둔다(녹음 사용량 저장소와 같다).
 * 결제 표(시도·환불)는 연결 조회로 읽기만 한다.
 */
@Repository
class TransactionCollectionRepositoryImpl(private val jdbc: NamedParameterJdbcTemplate) :
    TransactionCollectionRepository {
    override fun findPaymentScopes(): List<ProviderScope> = jdbc.query(
        "SELECT DISTINCT provider, mode, merchant_id FROM billing_payment_attempts ORDER BY provider, mode, merchant_id",
    ) { rs, _ -> scopeOf(rs) }

    override fun hasWork(now: Instant): Boolean = requireNotNull(
        jdbc.queryForObject(
            """
            SELECT EXISTS (SELECT 1 FROM billing_remote_transactions WHERE status = 'RECEIVED')
                OR EXISTS (SELECT 1 FROM billing_remote_transactions
                            WHERE status = 'PENDING_APPLY' AND (next_apply_at IS NULL OR next_apply_at <= :now))
                OR EXISTS (SELECT 1 FROM billing_remote_transactions WHERE status = 'APPLYING' AND lease_until <= :now)
            """,
            mapOf("now" to ts(now)),
            Boolean::class.java,
        ),
    )

    override fun stage(scope: ProviderScope, transactions: List<RemoteTransaction>, now: Instant): Int =
        transactions.sumOf { tx ->
            val inserted = jdbc.update(
                """
                INSERT INTO billing_remote_transactions (
                  id, provider, mode, merchant_id, remote_record_key, payment_key, order_id, remote_status, occurred_at, amount,
                  currency, financial_fingerprint, safe_payload, status, created_at, updated_at)
                VALUES (:id, :provider, :mode, :merchantId, :key, :paymentKey, :orderId, :status, :occurredAt, :amount, :currency,
                  :fingerprint,
                  jsonb_build_object('paymentKey', CAST(:paymentKey AS TEXT), 'orderId', CAST(:orderId AS TEXT),
                    'status', CAST(:status AS TEXT), 'amount', CAST(:amount AS BIGINT), 'currency', CAST(:currency AS TEXT),
                    'transactionAt', CAST(:occurredAtText AS TEXT)),
                  'RECEIVED', :now, :now)
                ON CONFLICT (provider, mode, merchant_id, remote_record_key) DO NOTHING
                """,
                txParams(scope, tx)
                    .addValue("id", TSID.Factory.getTsid().toString())
                    .addValue("now", ts(now)),
            )
            if (inserted == 0) markConflict(scope, tx, now)
            inserted
        }

    override fun recordDay(scope: ProviderScope, day: LocalDate, complete: Boolean, now: Instant) {
        jdbc.update(
            """
            INSERT INTO billing_transaction_collection_days (provider, mode, merchant_id, day, read_at, created_at)
            VALUES (:provider, :mode, :merchantId, :day, :readAt, :now)
            ON CONFLICT (provider, mode, merchant_id, day)
              DO UPDATE SET read_at = coalesce(billing_transaction_collection_days.read_at, EXCLUDED.read_at)
            """,
            params(scope)
                .addValue("day", day)
                .addValue("readAt", ts(now).takeIf { complete })
                .addValue("now", ts(now)),
        )
    }

    override fun dropDaysBefore(oldest: LocalDate): List<Pair<ProviderScope, LocalDate>> = jdbc.query(
        """
        DELETE FROM billing_transaction_collection_days WHERE day < :oldest
        RETURNING provider, mode, merchant_id, day, read_at
        """,
        mapOf("oldest" to oldest),
    ) { rs, _ ->
        (scopeOf(rs) to rs.getObject("day", LocalDate::class.java)).takeIf { rs.getTimestamp("read_at") == null }
    }
        .filterNotNull()

    // 같은 키·같은 지문이면 이미 아는 거래라 아무것도 안 한다. 지문이 다르면 원 사실은 두고 분류로 되돌린다
    private fun markConflict(scope: ProviderScope, tx: RemoteTransaction, now: Instant) {
        jdbc.update(
            """
            UPDATE billing_remote_transactions
               SET conflicting_fingerprint = :fingerprint, status = 'RECEIVED', reason = NULL, matched_attempt_id = NULL,
                   matched_subscription_id = NULL, matched_contract_id = NULL, matched_refund_id = NULL,
                   classified_at = NULL, updated_at = :now
             WHERE provider = :provider AND mode = :mode AND merchant_id = :merchantId AND remote_record_key = :key
               AND financial_fingerprint <> :fingerprint
               AND conflicting_fingerprint IS DISTINCT FROM :fingerprint
            """,
            txParams(scope, tx).addValue("now", ts(now)),
        )
    }

    override fun findReceivedIds(limit: Int): List<String> = jdbc.queryForList(
        "SELECT id FROM billing_remote_transactions WHERE status = 'RECEIVED' ORDER BY id LIMIT :limit",
        mapOf("limit" to limit),
        String::class.java,
    ).filterNotNull()

    override fun lockReceived(id: String): StagedTransaction? = jdbc.query(
        "SELECT * FROM billing_remote_transactions WHERE id = :id AND status = 'RECEIVED' FOR UPDATE SKIP LOCKED",
        mapOf("id" to id),
    ) { rs, _ ->
        StagedTransaction(
            id = rs.getString("id"),
            scope = scopeOf(rs),
            transaction = remoteTransactionOf(rs),
            conflictingFingerprint = rs.getString("conflicting_fingerprint"),
        )
    }.firstOrNull()

    override fun classify(id: String, classification: Classification, now: Instant) {
        jdbc.update(
            """
            UPDATE billing_remote_transactions
               SET status = :status, reason = :reason, matched_attempt_id = :attemptId, matched_subscription_id = :subscriptionId,
                   matched_contract_id = :contractId, matched_refund_id = :refundId, classified_at = :now, updated_at = :now
             WHERE id = :id AND status = 'RECEIVED'
            """,
            MapSqlParameterSource()
                .addValue("id", id)
                .addValue("status", classification.status.name)
                .addValue("reason", classification.reason?.name)
                .addValue("attemptId", classification.attempt?.attemptId)
                .addValue("subscriptionId", classification.attempt?.subscriptionId)
                .addValue("contractId", classification.attempt?.contractId)
                .addValue("refundId", classification.refundId)
                .addValue("now", ts(now)),
        )
    }

    override fun findAttemptIdByPaymentKey(scope: ProviderScope, paymentKey: String): String? = jdbc.queryForList(
        """
        SELECT id FROM billing_payment_attempts
         WHERE provider = :provider AND mode = :mode AND merchant_id = :merchantId AND payment_key = :key
        """,
        params(scope).addValue("key", paymentKey),
        String::class.java,
    ).firstOrNull()

    override fun findAttemptIdByOrderId(scope: ProviderScope, orderId: String): String? = jdbc.queryForList(
        """
        SELECT id FROM billing_payment_attempts
         WHERE provider = :provider AND mode = :mode AND merchant_id = :merchantId AND order_id = :key
        """,
        params(scope).addValue("key", orderId),
        String::class.java,
    ).firstOrNull()

    override fun existsContradictionFor(attemptId: String): Boolean = requireNotNull(
        jdbc.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1 FROM billing_remote_transactions
               WHERE matched_attempt_id = :id AND status = 'QUARANTINED' AND apply_code IS DISTINCT FROM 'LOOKUP_EXHAUSTED')
            """,
            mapOf("id" to attemptId),
            Boolean::class.java,
        ),
    )

    override fun findListGapCandidates(
        scope: ProviderScope,
        day: LocalDate,
        notAfter: Instant,
    ): List<ListGapCandidate> = jdbc.query(
        LIST_GAP_CANDIDATES,
        params(scope)
            .addValue("from", ts(day.atStartOfDay(SERVICE_ZONE).toInstant()))
            .addValue("to", ts(day.plusDays(1).atStartOfDay(SERVICE_ZONE).toInstant()))
            .addValue("notAfter", ts(notAfter)),
    ) { rs, _ -> ListGapCandidate(ListGapKind.valueOf(rs.getString("kind")), rs.getString("id")) }

    override fun recordListGapCheck(
        candidate: ListGapCandidate,
        day: LocalDate,
        outcome: ListGapOutcome,
        reason: ListGapReason?,
        now: Instant,
    ): Boolean = jdbc.update(
        """
        INSERT INTO billing_list_gap_checks (id, payment_attempt_id, refund_id, day, outcome, reason, checked_at)
        VALUES (:id, :attemptId, :refundId, :day, :outcome, :reason, :now)
        ON CONFLICT DO NOTHING
        """,
        MapSqlParameterSource()
            .addValue("id", TSID.Factory.getTsid().toString())
            .addValue("attemptId", candidate.id.takeIf { candidate.kind == ListGapKind.ATTEMPT })
            .addValue("refundId", candidate.id.takeIf { candidate.kind == ListGapKind.REFUND })
            .addValue("day", day)
            .addValue("outcome", outcome.name)
            .addValue("reason", reason?.name)
            .addValue("now", ts(now)),
    ) > 0

    /** `SKIP LOCKED` 라 두 작업자가 같은 행을 동시에 집지 않는다. 결과 TX 가 쥐고 있는 행도 건너뛴다. */
    @Transactional
    override fun claimApplicable(now: Instant, leaseUntil: Instant, limit: Int): List<ApplyClaim> = jdbc.query(
        """
        UPDATE billing_remote_transactions r
           SET status = 'APPLYING', claim_generation = r.claim_generation + 1, lease_until = :leaseUntil,
               next_apply_at = NULL, updated_at = :now
         WHERE r.id IN (
           SELECT id FROM billing_remote_transactions
            WHERE (status = 'PENDING_APPLY' AND (next_apply_at IS NULL OR next_apply_at <= :now))
               OR (status = 'APPLYING' AND lease_until <= :now)
            ORDER BY id
            LIMIT :limit
              FOR UPDATE SKIP LOCKED)
        RETURNING r.*
        """,
        mapOf("now" to ts(now), "leaseUntil" to ts(leaseUntil), "limit" to limit),
    ) { rs, _ ->
        ApplyClaim(
            id = rs.getString("id"),
            scope = scopeOf(rs),
            transaction = remoteTransactionOf(rs),
            reason = RemoteTransactionReason.valueOf(rs.getString("reason")),
            attempt = AttemptLink(
                rs.getString("matched_attempt_id"),
                rs.getString("matched_subscription_id"),
                rs.getString("matched_contract_id"),
            ),
            refundId = rs.getString("matched_refund_id"),
            claimGeneration = rs.getLong("claim_generation"),
        )
    }.sortedBy { it.id }

    override fun lockApplying(id: String, claimGeneration: Long): Boolean = jdbc.query(
        """
        SELECT id FROM billing_remote_transactions
         WHERE id = :id AND status = 'APPLYING' AND claim_generation = :generation
           FOR UPDATE
        """,
        mapOf("id" to id, "generation" to claimGeneration),
    ) { rs, _ -> rs.getString(1) }.isNotEmpty()

    override fun finishApply(id: String, outcome: ApplyOutcome, now: Instant) {
        jdbc.update(
            """
            UPDATE billing_remote_transactions
               SET status = :status, apply_code = :code, next_apply_at = :nextApplyAt, lease_until = NULL,
                   applied_at = :appliedAt, updated_at = :now
             WHERE id = :id AND status = 'APPLYING'
            """,
            MapSqlParameterSource()
                .addValue("id", id)
                .addValue("status", outcome.status.name)
                .addValue("code", outcome.code?.name)
                .addValue("nextApplyAt", outcome.nextApplyAt?.let(::ts))
                .addValue("appliedAt", ts(now).takeIf { outcome.status == RemoteTransactionStatus.APPLIED })
                .addValue("now", ts(now)),
        )
    }

    private fun params(scope: ProviderScope) = MapSqlParameterSource()
        .addValue("provider", scope.provider.name)
        .addValue("mode", scope.mode.name)
        .addValue("merchantId", scope.merchantId)

    private fun txParams(scope: ProviderScope, tx: RemoteTransaction) = params(scope)
        .addValue("key", tx.remoteKey)
        .addValue("paymentKey", tx.paymentKey)
        .addValue("orderId", tx.orderId)
        .addValue("status", tx.status)
        .addValue("occurredAt", ts(tx.occurredAt))
        .addValue("occurredAtText", tx.occurredAt.toString())
        .addValue("amount", tx.amount)
        .addValue("currency", tx.currency)
        .addValue("fingerprint", tx.financialFingerprint())

    private companion object {
        // 짝은 승인이면 같은 주문번호의 승인(DONE) 행, 환불이면 같은 취소 거래 키의 행이다(같은 상점 안). 취소 행의 날짜는 PG 가 정하는 날이라 날짜로 묻지 않는다
        val LIST_GAP_CANDIDATES = """
            SELECT 'ATTEMPT' AS kind, a.id
              FROM billing_payment_attempts a
             WHERE a.provider = :provider AND a.mode = :mode AND a.merchant_id = :merchantId
               AND a.status = 'SUCCEEDED' AND a.approved_at >= :from AND a.approved_at < :to AND a.approved_at <= :notAfter
               AND NOT EXISTS (SELECT 1 FROM billing_remote_transactions t
                                WHERE t.provider = a.provider AND t.mode = a.mode AND t.merchant_id = a.merchant_id
                                  AND t.order_id = a.order_id AND t.remote_status = 'DONE')
               AND NOT EXISTS (SELECT 1 FROM billing_list_gap_checks c WHERE c.payment_attempt_id = a.id)
            UNION ALL
            SELECT 'REFUND', r.id
              FROM billing_refunds r
             WHERE r.provider = :provider AND r.mode = :mode AND r.merchant_id = :merchantId
               AND r.status = 'SUCCEEDED' AND r.completed_at >= :from AND r.completed_at < :to AND r.completed_at <= :notAfter
               AND NOT EXISTS (SELECT 1 FROM billing_remote_transactions t
                                WHERE t.provider = r.provider AND t.mode = r.mode AND t.merchant_id = r.merchant_id
                                  AND t.remote_record_key = r.remote_transaction_key)
               AND NOT EXISTS (SELECT 1 FROM billing_list_gap_checks c WHERE c.refund_id = r.id)
            ORDER BY 1, 2
        """.trimIndent()

        fun ts(instant: Instant): Timestamp = Timestamp.from(instant)

        fun scopeOf(rs: ResultSet) = ProviderScope(
            BillingProvider.valueOf(rs.getString("provider")),
            BillingMode.valueOf(rs.getString("mode")),
            rs.getString("merchant_id"),
        )

        fun remoteTransactionOf(rs: ResultSet) = RemoteTransaction(
            remoteKey = rs.getString("remote_record_key"),
            paymentKey = rs.getString("payment_key"),
            orderId = rs.getString("order_id"),
            status = rs.getString("remote_status"),
            amount = rs.getLong("amount"),
            currency = rs.getString("currency"),
            occurredAt = rs.getTimestamp("occurred_at").toInstant(),
            merchantId = rs.getString("merchant_id"),
        )
    }
}
