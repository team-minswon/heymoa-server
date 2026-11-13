package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingOperators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.fixture.BillingFixtures.Companion.id13
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant

/**
 * 결제 이상 감시(APP-1575)의 집계. 정상 흐름(구매·사용자 환불)이 끝난 뒤에는 모두 0 이고, 각 이상은 그 모양을 DB 에 넣으면 그 항목만큼 센다.
 * 이상한 모양은 정상 경로로 만들 수 없으니 실제 구매 흐름이 만든 행을 SQL 로 바꿔 만든다.
 */
class WatchBillingIT(
    private val watchRepository: BillingWatchRepository,
    private val runBillingTickService: RunBillingTickService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val operators: BillingOperators,
    private val collectTransactions: CollectTransactionsService,
    private val collectionTick: RunTransactionCollectionTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        source.reset()
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `빈 DB 와 정상 구매·사용자 환불 뒤에는 모두 0 이다`() {
        assertThat(counts().clear).isTrue()

        val team = scenario.team()
        val (root, paid) = purchased(team)
        assertThat(counts().clear).isTrue()

        requestOperatorRefundService(
            RequestOperatorRefundCommand(
                team.adminId.also(operators::allow),
                requireNotNull(paid.id),
                "문의로 환불",
                "refund-1",
            ),
        )
        runBillingTickService()
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ENDED)
        assertThat(counts().clear).isTrue()
    }

    @Test
    fun `예정 시각·리스가 지난 지 오래된 승인·환불·등록을 밀린 일로 센다`() {
        val (_, paid) = purchased(scenario.team())
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        val unknown = purchasedAttempt(scenario.team())
        val issuing = scenario.create(scenario.team()).setupId
        val old = Instant.now() - Duration.ofHours(1)
        insertRefund(paid, "PENDING", nextAttemptAt = Instant.now())
        // 방금 예정된 일은 밀린 것이 아니다
        assertThat(counts().clear).isTrue()

        jdbcTemplate.update("UPDATE billing_payment_attempts SET next_attempt_at = ? WHERE id = ?", ts(old), unknown)
        jdbcTemplate.update("UPDATE billing_refunds SET next_attempt_at = ?", ts(old))
        // 카드 제출이 선점한 채 결과를 반영하지 못했다(복구가 닫기 전)
        jdbcTemplate.update(
            "UPDATE billing_setups SET status = 'ISSUING', lease_until = ? WHERE id = ?",
            ts(old),
            issuing,
        )

        val counts = counts()
        assertThat(counts.stalledAttempts).isEqualTo(1)
        assertThat(counts.stalledRefunds).isEqualTo(1)
        assertThat(counts.stalledSetups).isEqualTo(1)
    }

    @Test
    fun `생성된 지 오래된 받음·적용 대기와 리스가 지난 적용 중 원격 거래를 대사 적체로 세고 격리된 것과 리스가 살아 있는 것은 뺀다`() {
        purchased(scenario.team())
        val keys = listOf("received", "pending", "applying-expired", "applying-live", "quarantined")
        keys.forEachIndexed { i, key ->
            source.add(
                key,
                ScriptedTransactionSource.closedDay() + Duration.ofSeconds(i.toLong()),
                orderId = "order-$key",
            )
        }
        collectTransactions()
        // 방금 받은 거래는 적체가 아니다
        assertThat(counts().stalledRemoteTransactions).isZero()

        val old = Instant.now() - Duration.ofHours(1)
        val soon = Instant.now() + Duration.ofMinutes(5)
        // 재시도마다 바뀌는 갱신 시각은 지금이어도 생성 시각으로 잰다
        jdbcTemplate.update("UPDATE billing_remote_transactions SET created_at = ?, updated_at = now()", ts(old))
        fun status(key: String, status: String, lease: Instant? = null) = jdbcTemplate.update(
            "UPDATE billing_remote_transactions SET status = ?, lease_until = ?, classified_at = now(), " +
                "reason = 'UNKNOWN_APPROVAL' WHERE remote_record_key = ?",
            status,
            lease?.let(::ts),
            key,
        )
        status("pending", "PENDING_APPLY")
        status("applying-expired", "APPLYING", old)
        status("applying-live", "APPLYING", soon)
        // 분류가 끝난 격리는 대사 적체가 아니라 수동 확인 대기로 센다
        status("quarantined", "QUARANTINED")

        assertThat(counts().stalledRemoteTransactions).isEqualTo(3)
    }

    @Test
    fun `수동 확인 대기 네 가지를 센다`() {
        val (root, paid) = purchased(scenario.team())
        jdbcTemplate.update("UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?", paid.id)
        insertRefund(paid, "FAILED", manualReview = true)
        jdbcTemplate.update(
            "UPDATE billing_payment_methods SET key_deletion_manual_review = true WHERE subscription_id = ?",
            root.id,
        )
        // 우리 시도에 이어지지 않는 목록 거래는 UNMATCHED 로 격리된다
        source.add("t1", ScriptedTransactionSource.closedDay(), paymentKey = "pay-none", orderId = "order-none")
        collectTransactions()
        collectionTick()

        val counts = counts()

        assertThat(counts.reviewAttempts).isEqualTo(1)
        assertThat(counts.reviewRefunds).isEqualTo(1)
        assertThat(counts.keyDeletionReviews).isEqualTo(1)
        assertThat(counts.quarantinedTransactions).isEqualTo(1)
    }

    @Test
    fun `지급·환불·수동 확인 어디에도 묶이지 않은 승인을 센다`() {
        val (_, paid) = purchased(scenario.team())
        jdbcTemplate.update("DELETE FROM billing_entitlement_grants WHERE source_payment_attempt_id = ?", paid.id)

        assertThat(counts().unboundApprovals).isEqualTo(1)
    }

    @Test
    fun `승인 없는 PAID cycle 을 센다`() {
        val (_, paid) = purchased(scenario.team())
        jdbcTemplate.update("UPDATE billing_payment_attempts SET status = 'FAILED' WHERE id = ?", paid.id)

        assertThat(counts().paidCyclesWithoutApproval).isEqualTo(1)
    }

    @Test
    fun `유효한 유료 지급이 없는 ACTIVE 구독을 센다`() {
        val (_, paid) = purchased(scenario.team())
        jdbcTemplate.update(
            "UPDATE billing_entitlement_grants SET status = 'REVOKED', revoked_at = now() " +
                "WHERE source_payment_attempt_id = ?",
            paid.id,
        )

        assertThat(counts().activeWithoutGrant).isEqualTo(1)
    }

    @Test
    fun `환불이 끝났는데 그 승인의 지급이 살아 있으면 센다`() {
        val (_, paid) = purchased(scenario.team())
        insertRefund(paid, "SUCCEEDED")

        assertThat(counts().refundedWithActiveGrant).isEqualTo(1)
    }

    @Test
    fun `최근 상품 버전이 바뀌어 기간 끝으로 끝난 구독을 센다`() {
        val (root, _) = purchased(scenario.team())
        jdbcTemplate.update(
            "UPDATE billing_subscriptions SET status = 'ENDED', closed_reason = 'EXPIRED', " +
                "policy_version = 'OLD_V0', updated_at = now() WHERE id = ?",
            root.id,
        )

        assertThat(counts().policyEndedSubscriptions).isEqualTo(1)
        val later = Instant.now() + Duration.ofDays(2)
        val tomorrow = watchRepository.count(later, later, later - Duration.ofHours(24), POLICY)
        assertThat(tomorrow.policyEndedSubscriptions).isZero()
    }

    private fun counts(): BillingWatchCounts {
        val now = Instant.now()
        return watchRepository.count(now, now - Duration.ofMinutes(15), now - Duration.ofHours(24), POLICY)
    }

    private fun purchased(team: BillingScenario.Team): Pair<Subscription, PaymentAttempt> {
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        return root to attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()
    }

    /** 실행 tick 한 번 뒤의 그 공간 시도 id. */
    private fun purchasedAttempt(team: BillingScenario.Team): String {
        scenario.completed(team)
        runBillingTickService()
        return requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT a.id FROM billing_payment_attempts a " +
                    "JOIN billing_subscriptions s ON s.id = a.subscription_id " +
                    "WHERE s.workspace_id = ? AND a.status = 'UNKNOWN'",
                String::class.java,
                team.workspaceId,
            ),
        )
    }

    private fun insertRefund(
        paid: PaymentAttempt,
        status: String,
        nextAttemptAt: Instant? = null,
        manualReview: Boolean = false,
    ) = jdbcTemplate.update(
        """
        INSERT INTO billing_refunds (id, subscription_id, contract_id, payment_attempt_id, provider, mode, merchant_id,
          amount_krw, origin, status, idempotency_key, remote_transaction_key, reason_code, requested_by_user_id,
          next_attempt_at, claim_generation, completed_at, requires_manual_review, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPERATOR', ?, ?, ?, 'USER_REQUEST', ?, ?, 0, ?, ?, now(), now())
        """.trimIndent(),
        id13(),
        paid.subscriptionId,
        paid.contractId,
        paid.id,
        paid.scope.provider.name,
        paid.scope.mode.name,
        paid.scope.merchantId,
        paid.amountKrw,
        status,
        "idem-${id13()}",
        if (status == "SUCCEEDED") "tx-${id13()}" else null,
        id13(),
        nextAttemptAt?.let(::ts),
        if (status == "SUCCEEDED" || status == "FAILED") ts(Instant.now()) else null,
        manualReview,
    )

    private fun ts(at: Instant) = Timestamp.from(at)

    private companion object {
        const val POLICY = "TEST_MONTHLY_V1"
    }
}
