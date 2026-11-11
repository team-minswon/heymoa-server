package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.ApplyClaim
import com.heymoa.billing.application.ApplyOutcome
import com.heymoa.billing.application.AttemptLink
import com.heymoa.billing.application.Classification
import com.heymoa.billing.application.ScanUpdate
import com.heymoa.billing.application.StagedTransaction
import com.heymoa.billing.application.TransactionCollectionRepository
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.ScanStatus
import com.heymoa.billing.domain.TransactionQuery
import com.heymoa.billing.domain.TransactionScan
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/**
 * 거래 수집 저장소(APP-1561). 두 표는 조건부 갱신·`ON CONFLICT`·`SKIP LOCKED` 만으로 쓰여 엔티티 없이 JDBC 로 둔다(녹음 사용량 저장소와 같다).
 * 결제 표(시도·환불)는 연결 조회로 읽기만 한다.
 */
@Repository
class TransactionCollectionRepositoryImpl(private val jdbc: NamedParameterJdbcTemplate) :
    TransactionCollectionRepository {
    override fun createScan(
        query: TransactionQuery,
        windowStart: Instant,
        status: ScanStatus,
        now: Instant,
    ): TransactionScan {
        val id = TSID.Factory.getTsid().toString()
        jdbc.update(
            """
            INSERT INTO billing_transaction_scans (
              id, provider, mode, merchant_id, window_start, window_end, coverage_start, page_limit, request_contract_version,
              query_fingerprint, page_number, fetched_count, inserted_count, status, claim_generation, next_attempt_at,
              completed_at, created_at, updated_at)
            VALUES (:id, :provider, :mode, :merchantId, :windowStart, :windowEnd, :coverageStart, :pageLimit, :contractVersion,
              :fingerprint, 0, 0, 0, :status, 0, :nextAttemptAt, :completedAt, :now, :now)
            """,
            params(query.scope)
                .addValue("id", id)
                .addValue("windowStart", ts(windowStart))
                .addValue("windowEnd", ts(query.windowEnd))
                .addValue("coverageStart", ts(query.coverageStart))
                .addValue("pageLimit", query.pageLimit)
                .addValue("contractVersion", query.contractVersion)
                .addValue("fingerprint", query.fingerprint())
                .addValue("status", status.name)
                .addValue("nextAttemptAt", ts(now).takeIf { status == ScanStatus.PENDING })
                .addValue("completedAt", ts(now).takeIf { status == ScanStatus.COMPLETED })
                .addValue("now", ts(now)),
        )
        return requireNotNull(findScan(id))
    }

    override fun findScan(id: String): TransactionScan? =
        jdbc.query("SELECT * FROM billing_transaction_scans WHERE id = :id", mapOf("id" to id), SCAN).firstOrNull()

    override fun hasWork(now: Instant): Boolean = requireNotNull(
        jdbc.queryForObject(
            """
            SELECT EXISTS (SELECT 1 FROM billing_transaction_scans WHERE status = 'PENDING' AND next_attempt_at <= :now)
                OR EXISTS (SELECT 1 FROM billing_transaction_scans WHERE status = 'PROCESSING' AND lease_until <= :now)
                OR EXISTS (SELECT 1 FROM billing_remote_transactions WHERE status = 'RECEIVED')
                OR EXISTS (SELECT 1 FROM billing_remote_transactions
                            WHERE status = 'PENDING_APPLY' AND (next_apply_at IS NULL OR next_apply_at <= :now))
                OR EXISTS (SELECT 1 FROM billing_remote_transactions WHERE status = 'APPLYING' AND lease_until <= :now)
            """,
            mapOf("now" to ts(now)),
            Boolean::class.java,
        ),
    )

    /** `SKIP LOCKED` 라 두 작업자가 같은 scan 을 동시에 집지 않는다. 집은 순간 세대가 올라 옛 작업자의 저장은 물러난다. */
    @Transactional
    override fun claimScans(now: Instant, leaseUntil: Instant, limit: Int): List<TransactionScan> = jdbc.query(
        """
        UPDATE billing_transaction_scans s
           SET status = 'PROCESSING', claim_generation = s.claim_generation + 1, lease_until = :leaseUntil,
               next_attempt_at = NULL, updated_at = :now
         WHERE s.id IN (
           SELECT id FROM billing_transaction_scans
            WHERE (status = 'PENDING' AND next_attempt_at <= :now) OR (status = 'PROCESSING' AND lease_until <= :now)
            ORDER BY id
            LIMIT :limit
              FOR UPDATE SKIP LOCKED)
        RETURNING s.*
        """,
        mapOf("now" to ts(now), "leaseUntil" to ts(leaseUntil), "limit" to limit),
        SCAN,
    ).sortedBy { it.id }

    override fun lockIfCurrent(scanId: String, claimGeneration: Long, startingAfter: String?): Boolean = jdbc.query(
        """
        SELECT id FROM billing_transaction_scans
         WHERE id = :id AND status = 'PROCESSING' AND claim_generation = :generation
           AND starting_after IS NOT DISTINCT FROM CAST(:cursor AS TEXT)
           FOR UPDATE
        """,
        mapOf("id" to scanId, "generation" to claimGeneration, "cursor" to startingAfter),
    ) { rs, _ -> rs.getString(1) }.isNotEmpty()

    override fun stage(scanId: String, scope: ProviderScope, transactions: List<RemoteTransaction>, now: Instant): Int =
        transactions.sumOf { tx ->
            val inserted = jdbc.update(
                """
                INSERT INTO billing_remote_transactions (
                  id, provider, mode, merchant_id, remote_record_key, payment_key, order_id, remote_status, occurred_at, amount,
                  currency, financial_fingerprint, safe_payload, first_scan_id, status, created_at, updated_at)
                VALUES (:id, :provider, :mode, :merchantId, :key, :paymentKey, :orderId, :status, :occurredAt, :amount, :currency,
                  :fingerprint,
                  jsonb_build_object('paymentKey', CAST(:paymentKey AS TEXT), 'orderId', CAST(:orderId AS TEXT),
                    'status', CAST(:status AS TEXT), 'amount', CAST(:amount AS BIGINT), 'currency', CAST(:currency AS TEXT),
                    'transactionAt', CAST(:occurredAtText AS TEXT)),
                  :scanId, 'RECEIVED', :now, :now)
                ON CONFLICT (provider, mode, merchant_id, remote_record_key) DO NOTHING
                """,
                txParams(scope, tx)
                    .addValue("id", TSID.Factory.getTsid().toString())
                    .addValue("scanId", scanId)
                    .addValue("now", ts(now)),
            )
            if (inserted == 0) markConflict(scope, tx, now)
            inserted
        }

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

    override fun updateScan(scanId: String, update: ScanUpdate, now: Instant) {
        jdbc.update(
            """
            UPDATE billing_transaction_scans
               SET status = :status, starting_after = :cursor, cursor_occurred_at = :cursorAt,
                   page_number = page_number + :pages, fetched_count = fetched_count + :fetched,
                   inserted_count = inserted_count + :inserted, lease_until = :leaseUntil, next_attempt_at = :nextAttemptAt,
                   error_code = :errorCode, completed_at = :completedAt, updated_at = :now
             WHERE id = :id
            """,
            MapSqlParameterSource()
                .addValue("id", scanId)
                .addValue("status", update.status.name)
                .addValue("cursor", update.startingAfter)
                .addValue("cursorAt", update.cursorOccurredAt?.let(::ts))
                .addValue("pages", update.pagesAdded)
                .addValue("fetched", update.fetchedAdded)
                .addValue("inserted", update.insertedAdded)
                .addValue("leaseUntil", update.leaseUntil?.let(::ts))
                .addValue("nextAttemptAt", update.nextAttemptAt?.let(::ts))
                .addValue("errorCode", update.errorCode)
                .addValue("completedAt", ts(now).takeIf { update.status == ScanStatus.COMPLETED })
                .addValue("now", ts(now)),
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

    override fun countStagedByStatus(scanId: String): Map<RemoteTransactionStatus, Long> = jdbc.query(
        "SELECT status, count(*) FROM billing_remote_transactions WHERE first_scan_id = :id GROUP BY status",
        mapOf("id" to scanId),
    ) { rs, _ -> RemoteTransactionStatus.valueOf(rs.getString(1)) to rs.getLong(2) }.toMap()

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

        fun ResultSet.instant(column: String): Instant? = getTimestamp(column)?.toInstant()

        val SCAN = RowMapper { rs, _ ->
            TransactionScan(
                id = rs.getString("id"),
                scope = scopeOf(rs),
                windowStart = requireNotNull(rs.instant("window_start")),
                windowEnd = requireNotNull(rs.instant("window_end")),
                coverageStart = requireNotNull(rs.instant("coverage_start")),
                pageLimit = rs.getInt("page_limit"),
                requestContractVersion = rs.getString("request_contract_version"),
                queryFingerprint = rs.getString("query_fingerprint"),
                startingAfter = rs.getString("starting_after"),
                cursorOccurredAt = rs.instant("cursor_occurred_at"),
                pageNumber = rs.getInt("page_number"),
                fetchedCount = rs.getLong("fetched_count"),
                insertedCount = rs.getLong("inserted_count"),
                status = ScanStatus.valueOf(rs.getString("status")),
                claimGeneration = rs.getLong("claim_generation"),
                leaseUntil = rs.instant("lease_until"),
                nextAttemptAt = rs.instant("next_attempt_at"),
                errorCode = rs.getString("error_code"),
                completedAt = rs.instant("completed_at"),
            )
        }
    }
}
