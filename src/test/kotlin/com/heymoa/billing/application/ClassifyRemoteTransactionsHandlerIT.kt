package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedTransactionSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant

class ClassifyRemoteTransactionsHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
    private val collectTransactions: CollectTransactionsService,
    private val collectionTick: RunTransactionCollectionTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        source.reset()
    }

    @AfterEach
    fun verify() {
        pg.verifyNoCallInTransaction()
        source.verifyNoCallInTransaction()
    }

    @Test
    fun `결과 불명으로 남은 우리 시도의 승인이 목록에 있으면 적용 대기로 잇고 시도·구독은 그대로 둔다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        val attempt = purchase(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.UNKNOWN)
        val approved = pg.approvals.values.single()
        source.add("t1", recent(), "DONE", attempt.amountKrw, approved.paymentKey, attempt.orderId)
        pg.lookupVisible = false

        collect()

        assertThat(staged("t1")).isEqualTo(
            Staged(RemoteTransactionStatus.PENDING_APPLY, RemoteTransactionReason.UNKNOWN_APPROVAL, attempt.id),
        )
        val after = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(after.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(after.requiresManualReview).isFalse()
        assertThat(subscriptionStatus(team)).isEqualTo(SubscriptionStatus.FREE)
    }

    @Test
    fun `우리는 승인으로 아는데 목록에 취소가 있으면 승인은 일치 취소는 적용 대기이고 권한은 그대로다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.SUCCEEDED)
        val paymentKey = requireNotNull(attempt.paymentKey)
        source.add("t1", recent(), "DONE", attempt.amountKrw, paymentKey, attempt.orderId)
        source.add("t2", recent() + Duration.ofMinutes(1), "CANCELED", attempt.amountKrw, paymentKey, attempt.orderId)

        collect()

        assertThat(staged("t1")).isEqualTo(Staged(RemoteTransactionStatus.MATCHED, null, attempt.id))
        assertThat(staged("t2")).isEqualTo(
            Staged(RemoteTransactionStatus.PENDING_APPLY, RemoteTransactionReason.UNKNOWN_CANCEL, attempt.id),
        )
        assertThat(subscriptionStatus(team)).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(requireNotNull(attempts.findById(requireNotNull(attempt.id))).requiresManualReview).isFalse()
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM billing_refunds", Long::class.java)).isZero()
    }

    @Test
    fun `망취소로 취소된 첫 구매를 보상 환불로 닫았으면 그 승인과 취소는 모두 일치이고 격리하지 않는다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        val attempt = purchase(team)
        val sent = requireNotNull(attempt.firstDispatchedAt)
        pg.lookupVisible = false
        listOf(45L, 75L, 105L).forEach { recoverBillingChargeTickService(sent + Duration.ofSeconds(it)) }
        runBillingTickService(sent + Duration.ofMinutes(2))
        val closed = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(closed.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.netCancelRequests.get()).isEqualTo(1)
        val canceled = pg.cancels.values.single()
        source.add("t1", recent(), "DONE", attempt.amountKrw, closed.paymentKey, attempt.orderId)
        source.add(
            canceled.transactionKey,
            recent() + Duration.ofMinutes(1),
            "CANCELED",
            attempt.amountKrw,
            closed.paymentKey,
            attempt.orderId,
        )

        collect()

        assertThat(staged("t1")).isEqualTo(Staged(RemoteTransactionStatus.MATCHED, null, attempt.id))
        assertThat(staged(canceled.transactionKey)).isEqualTo(Staged(RemoteTransactionStatus.MATCHED, null, attempt.id))
        assertThat(requireNotNull(attempts.findById(requireNotNull(attempt.id))).requiresManualReview).isFalse()
        assertThat(subscriptionStatus(team)).isEqualTo(SubscriptionStatus.FREE)
    }

    @Test
    fun `거절로 닫은 시도의 늦은 승인을 우리 보상 환불로 돌려줬으면 다음 대사의 승인과 취소는 조회 없이 모두 일치다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.DECLINE)
        val attempt = purchase(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.FAILED)
        val approved = ChargeApproved("pay-late", Instant.now(), attempt.amountKrw)
        pg.approvals[ScriptedBillingProvider.Effect(attempt.orderId, attempt.amountKrw)] = approved
        applyChargeResultHandler.apply(requireNotNull(attempt.id), attempt.claimGeneration, approved, Instant.now())
        runBillingTickService(Instant.now() + Duration.ofMinutes(1))
        val canceled = pg.cancels.values.single()
        source.add("t1", recent(), "DONE", attempt.amountKrw, "pay-late", attempt.orderId)
        source.add(
            canceled.transactionKey,
            recent() + Duration.ofMinutes(1),
            "CANCELED",
            attempt.amountKrw,
            "pay-late",
            attempt.orderId,
        )
        val finds = pg.findRequests.get()

        collect()

        assertThat(staged("t1")).isEqualTo(Staged(RemoteTransactionStatus.MATCHED, null, attempt.id))
        assertThat(staged(canceled.transactionKey)).isEqualTo(Staged(RemoteTransactionStatus.MATCHED, null, attempt.id))
        assertThat(pg.findRequests.get()).isEqualTo(finds)
        val after = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(after.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(after.requiresManualReview).isFalse()
        assertThat(subscriptionStatus(team)).isEqualTo(SubscriptionStatus.FREE)
    }

    @Test
    fun `미매칭·금액 모순·부분 취소는 격리하고 연결된 시도에는 수동 확인을 세운다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        val paymentKey = requireNotNull(attempt.paymentKey)
        source.add("t1", recent(), "DONE", attempt.amountKrw + 1, paymentKey, attempt.orderId)
        source.add("t2", recent() + Duration.ofMinutes(1), "CANCELED", 100, paymentKey, attempt.orderId)
        source.add("t3", recent() + Duration.ofMinutes(2), "DONE", 9_900, "pay-stranger", "order-stranger")

        collect()

        assertThat(staged("t1").reason).isEqualTo(RemoteTransactionReason.AMOUNT_MISMATCH)
        assertThat(staged("t2").reason).isEqualTo(RemoteTransactionReason.PARTIAL_CANCEL)
        assertThat(
            staged("t3"),
        ).isEqualTo(Staged(RemoteTransactionStatus.QUARANTINED, RemoteTransactionReason.UNMATCHED, null))
        assertThat(
            listOf(staged("t1"), staged("t2")).map {
                it.status
            },
        ).containsOnly(RemoteTransactionStatus.QUARANTINED)
        val flagged = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(flagged.requiresManualReview).isTrue()
        assertThat(flagged.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(subscriptionStatus(team)).isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `같은 원격 키가 다른 금융 내용으로 다시 오면 원 사실을 덮지 않고 격리한다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        val original = source.add("t1", recent(), "DONE", attempt.amountKrw, attempt.paymentKey, attempt.orderId)
        collect()
        assertThat(staged("t1").status).isEqualTo(RemoteTransactionStatus.MATCHED)

        source.ledger.clear()
        source.ledger += original.copy(amount = original.amount * 2)
        collect()

        assertThat(staged("t1")).isEqualTo(
            Staged(RemoteTransactionStatus.QUARANTINED, RemoteTransactionReason.FINGERPRINT_CONFLICT, attempt.id),
        )
        assertThat(jdbcTemplate.queryForObject("SELECT amount FROM billing_remote_transactions", Long::class.java))
            .isEqualTo(original.amount)
        assertThat(requireNotNull(attempts.findById(requireNotNull(attempt.id))).requiresManualReview).isTrue()
    }

    private data class Staged(
        val status: RemoteTransactionStatus,
        val reason: RemoteTransactionReason?,
        val attemptId: String?,
    )

    private fun staged(key: String): Staged = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT status, reason, matched_attempt_id FROM billing_remote_transactions WHERE remote_record_key = ?",
            { rs, _ ->
                Staged(
                    RemoteTransactionStatus.valueOf(rs.getString(1)),
                    rs.getString(2)?.let(RemoteTransactionReason::valueOf),
                    rs.getString(3),
                )
            },
            key,
        ),
    )

    private fun purchase(team: BillingScenario.Team): PaymentAttempt {
        scenario.completed(team)
        runBillingTickService()
        val subscriptionId = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)?.id)
        val attemptId = jdbcTemplate.queryForObject(
            "SELECT id FROM billing_payment_attempts WHERE subscription_id = ?",
            String::class.java,
            subscriptionId,
        )
        return requireNotNull(attempts.findById(requireNotNull(attemptId)))
    }

    private fun subscriptionStatus(team: BillingScenario.Team) =
        requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status

    private fun recent(): Instant = ScriptedTransactionSource.closedDay()

    private fun collect() {
        collectTransactions()
        collectionTick()
    }
}
