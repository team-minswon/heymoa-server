package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestBillingRefundCommand
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.RemoteApplyCode
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.CancelEffect
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.concurrent.commitBehind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 거래 대사의 적용 절반(APP-1561). 분류가 적용 대기로 둔 행을 PG 단건 조회로 확정해 기존 결과 handler 로 반영하는지 DB 행으로 본다.
 * 시도·환불은 실제 구매 흐름이 만들고, PG 쪽 「밖에서 일어난 일」(응답 유실 뒤 승인, 상점 화면 취소)은 시험 PG 장부에 직접 넣는다.
 */
class ApplyRemoteTransactionsHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val requestBillingRefundService: RequestBillingRefundService,
    private val createScan: CreateTransactionScanService,
    private val collectionTick: RunTransactionCollectionTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val cycles: CycleRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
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
    fun `결과 불명 시도의 목록 승인은 단건 조회로 확정해 권한을 주고 승인 요청은 다시 보내지 않는다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        val charges = pg.chargeRequests.get()
        val finds = pg.findRequests.get()

        collect()

        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.paymentKey).isEqualTo(pg.approvals.values.single().paymentKey)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(paidGrants()).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(charges)
        assertThat(pg.findRequests.get()).isEqualTo(finds + 1)
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    @Test
    fun `복구 한도가 세운 수동 확인은 대사가 승인을 확정하면 내려 새 청구를 막지 않는다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        // 일반 복구가 recovery-claim-limit 번 조회하고도 몰라 수동 확인을 세운 상태
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?",
            attempt.id,
        )

        collect()

        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(attempts.existsUnsettledBySubscriptionId(attempt.subscriptionId)).isFalse()
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    @Test
    fun `원격 거래가 모순으로 격리된 시도는 일반 복구가 승인을 확정해도 수동 확인을 남긴다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        val attempt = purchase(team)
        val approved = pg.approvals.values.single()
        source.add("t2", recent(), "DONE", attempt.amountKrw + 1, approved.paymentKey, attempt.orderId)
        collect()
        assertThat(attemptOf(attempt).requiresManualReview).isTrue()

        recoverBillingTickService(Instant.now() + Duration.ofHours(1))

        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isTrue()
    }

    @Test
    fun `일반 복구가 먼저 확정한 시도는 조회 없이 효과 없이 닫는다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        pg.lookupVisible = false
        collect()
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.PENDING_APPLY, null, 1))

        pg.lookupVisible = true
        recoverBillingTickService(Instant.now() + Duration.ofHours(1))
        assertThat(attemptOf(attempt).status).isEqualTo(AttemptStatus.SUCCEEDED)
        val finds = pg.findRequests.get()

        collectionTick(Instant.now() + Duration.ofHours(1))

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.ALREADY_SETTLED, 2))
        assertThat(pg.findRequests.get()).isEqualTo(finds)
        assertThat(paidGrants()).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
    }

    @Test
    fun `적용 결과 TX 가 root 잠금에 줄 선 동안 리스가 지난 두 번째 작업자는 그 행을 집지 못하고 효과는 하나다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        pg.lookupVisible = false
        collect()
        pg.lookupVisible = true
        val at = Instant.now() + Duration.ofHours(1)
        val finds = pg.findRequests.get()
        var second = -1

        commitBehind(
            transactionManager,
            held = {
                // 다른 결과 TX(일반 복구 등)가 root 를 쥐고 있다
                jdbcTemplate.queryForList(
                    "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                    attempt.subscriptionId,
                )
            },
            blocked = { collectionTick(at) },
            beforeCommit = {
                // 첫 작업자는 staging 행을 잠근 채 root 를 기다린다. 리스가 지났어도 두 번째 작업자는 그 행을 건너뛴다
                second =
                    CompletableFuture.supplyAsync {
                        collectionTick(at + Duration.ofMinutes(10))
                    }.get(10, TimeUnit.SECONDS)
            },
        )

        assertThat(second).isZero()
        assertThat(pg.findRequests.get()).isEqualTo(finds + 1)
        assertThat(attemptOf(attempt).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(paidGrants()).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 2))
    }

    @Test
    fun `리스가 지난 옛 작업자의 늦은 승인 조회 결과는 버려지고 새 작업자의 판단만 남는다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        pg.lookupVisible = false
        collect()
        val at = Instant.now() + Duration.ofHours(1)
        val calls = AtomicInteger()
        val oldHeld = CountDownLatch(1)
        val releaseOld = CountDownLatch(1)
        pg.onFindCharge = {
            if (calls.incrementAndGet() == 1) {
                oldHeld.countDown()
                check(releaseOld.await(10, TimeUnit.SECONDS))
            }
        }

        // 옛 작업자: 집고(세대 2) 조회에서 붙들린다. 풀리면 승인을 본다
        val old = CompletableFuture.supplyAsync { collectionTick(at) }
        check(oldHeld.await(10, TimeUnit.SECONDS))
        // 새 작업자: 리스가 지나 다시 집고(세대 3) 조회는 NotFound — 다시 볼 시각으로 돌린다
        collectionTick(at + Duration.ofMinutes(10))
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.PENDING_APPLY, null, 3))
        pg.lookupVisible = true
        releaseOld.countDown()
        old.get(10, TimeUnit.SECONDS)

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.PENDING_APPLY, null, 3))
        assertThat(attemptOf(attempt).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(paidGrants()).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)

        // 다음 차례에 다시 물어 확정한다
        collectionTick(at + Duration.ofDays(1))
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 4))
        assertThat(paidGrants()).isEqualTo(1)
    }

    @Test
    fun `단건 조회가 목록과 달리 승인이 아니라고 하면 금전 효과 없이 격리하고 시도에 수동 확인을 세운다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.DECLINE)
        val attempt = purchase(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.FAILED)
        source.add("t1", recent(), "DONE", attempt.amountKrw, "pay-ghost", attempt.orderId)

        collect()

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.QUARANTINED, RemoteApplyCode.LOOKUP_MISMATCH, 1))
        val after = attemptOf(attempt)
        assertThat(after.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(after.requiresManualReview).isTrue()
        assertThat(paidGrants()).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(count("billing_refunds")).isZero()
    }

    @Test
    fun `조회가 한도까지 확정하지 못하면 격리하고 그 횟수를 행에 남긴다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        pg.lookupVisible = false
        val finds = pg.findRequests.get()

        collect()
        (1..4).forEach { collectionTick(Instant.now() + Duration.ofDays(it.toLong())) }

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.QUARANTINED, RemoteApplyCode.LOOKUP_EXHAUSTED, 5))
        assertThat(pg.findRequests.get()).isEqualTo(finds + 5)
        assertThat(attemptOf(attempt).requiresManualReview).isTrue()
        assertThat(attemptOf(attempt).status).isEqualTo(AttemptStatus.UNKNOWN)
        // 격리한 행은 더 집지 않는다
        assertThat(collectionTick(Instant.now() + Duration.ofDays(30))).isZero()
    }

    @Test
    fun `지금 유료 cycle 결제가 밖에서 전액 취소되면 취소를 보내지 않고 권한을 거두고 구독을 끝낸다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        val cancel = externalCancel(attempt, "tx-ext-1")
        source.add("t1", recent(), "DONE", attempt.amountKrw, attempt.paymentKey, attempt.orderId)
        source.add(
            "tx-ext-1",
            recent() + Duration.ofMinutes(1),
            "CANCELED",
            attempt.amountKrw,
            attempt.paymentKey,
            attempt.orderId,
        )

        collect()

        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(attempt.id)))
        assertThat(refund.origin).isEqualTo(RefundOrigin.RECONCILIATION)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.remoteTransactionKey).isEqualTo(cancel)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.status,
        ).isEqualTo(GrantStatus.REVOKED)
        val root = rootOf(team)
        assertThat(root.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(root.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(pg.cancelRequests.get()).isZero()
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(row("tx-ext-1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    @Test
    fun `지난 cycle 결제가 밖에서 취소되면 환불 사실만 고치고 지금 cycle 의 구독과 권한은 그대로다`() {
        val team = scenario.team()
        val first = purchase(team)
        val end = requireNotNull(rootOf(team).currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewed = rootOf(team)
        assertThat(renewed.currentPaidCycleId).isNotEqualTo(first.cycleId)
        val renewal = attempts.findAllByCycleId(requireNotNull(renewed.currentPaidCycleId)).single()
        assertThat(renewal.status).isEqualTo(AttemptStatus.SUCCEEDED)
        externalCancel(first, "tx-ext-old")
        source.add("tx-ext-old", recent(), "CANCELED", first.amountKrw, first.paymentKey, first.orderId)

        collect()

        val root = rootOf(team)
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(root.currentPaidCycleId).isEqualTo(renewed.currentPaidCycleId)
        assertThat(root.currentPeriod).isEqualTo(renewed.currentPeriod)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(renewal.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(requireNotNull(cycles.findById(renewal.cycleId)).status).isEqualTo(CycleStatus.PAID)
        assertThat(requireNotNull(cycles.findById(first.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(first.id)))
        assertThat(refund.origin).isEqualTo(RefundOrigin.RECONCILIATION)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(pg.cancelRequests.get()).isZero()
        assertThat(row("tx-ext-old").status).isEqualTo(RemoteTransactionStatus.APPLIED)
    }

    @Test
    fun `진행 중인 사용자 환불이 있는 결제의 외부 취소는 그 환불로 확정하고 환불 효과는 하나다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        val requested = requestBillingRefundService(
            RequestBillingRefundCommand(
                workspaceId = team.workspaceId,
                userId = team.adminId,
                requestKey = "refund-1",
                paymentAttemptId = requireNotNull(attempt.id),
                amountKrw = attempt.amountKrw,
                expectedVersion = rootOf(team).version,
            ),
        )
        assertThat(requireNotNull(refunds.findById(requested.refundId)).status).isEqualTo(RefundStatus.PENDING)
        val cancel = externalCancel(attempt, "tx-ext-2")
        source.add("tx-ext-2", recent(), "CANCELED", attempt.amountKrw, attempt.paymentKey, attempt.orderId)

        collect()
        // 이미 확정된 환불은 실행 tick 이 PG 로 보내지 않는다
        runBillingTickService()

        val refund = requireNotNull(refunds.findById(requested.refundId))
        assertThat(refund.origin).isEqualTo(RefundOrigin.USER)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.remoteTransactionKey).isEqualTo(cancel)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(pg.cancelRequests.get()).isZero()
        assertThat(pg.cancels).hasSize(1)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(row("tx-ext-2")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    private data class Row(val status: RemoteTransactionStatus, val code: RemoteApplyCode?, val claims: Long)

    private fun row(key: String): Row = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT status, apply_code, claim_generation FROM billing_remote_transactions WHERE remote_record_key = ?",
            { rs, _ ->
                Row(
                    RemoteTransactionStatus.valueOf(rs.getString(1)),
                    rs.getString(2)?.let(RemoteApplyCode::valueOf),
                    rs.getLong(3),
                )
            },
            key,
        ),
    )

    /** 승인은 PG 에 남았지만 응답을 잃어 결과 불명인 첫 구매. 그 승인을 목록 행 `t1` 로 둔다. */
    private fun unknownPurchase(team: BillingScenario.Team): PaymentAttempt {
        pg.nextCharge(Charge.LOSE_RESPONSE)
        val attempt = purchase(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.UNKNOWN)
        val approved = pg.approvals.values.single()
        source.add("t1", recent(), "DONE", attempt.amountKrw, approved.paymentKey, attempt.orderId)
        return attempt
    }

    /** 우리 서버를 거치지 않은 상점 화면 전액 취소. PG 장부에만 남고 우리 취소 요청 수는 늘지 않는다. */
    private fun externalCancel(attempt: PaymentAttempt, transactionKey: String): String {
        pg.cancels[CancelEffect(requireNotNull(attempt.paymentKey), null, attempt.amountKrw)] =
            CancelCompleted(transactionKey, Instant.now())
        return transactionKey
    }

    private fun purchase(team: BillingScenario.Team): PaymentAttempt {
        scenario.completed(team)
        runBillingTickService()
        val subscriptionId = requireNotNull(rootOf(team).id)
        val attemptId = jdbcTemplate.queryForObject(
            "SELECT id FROM billing_payment_attempts WHERE subscription_id = ?",
            String::class.java,
            subscriptionId,
        )
        return requireNotNull(attempts.findById(requireNotNull(attemptId)))
    }

    private fun attemptOf(attempt: PaymentAttempt) = requireNotNull(attempts.findById(requireNotNull(attempt.id)))

    private fun rootOf(team: BillingScenario.Team): Subscription =
        requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))

    private fun paidGrants(): Int = count("billing_entitlement_grants WHERE source_kind = 'PAID' AND status = 'ACTIVE'")

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private fun recent(): Instant = Instant.now() - Duration.ofMinutes(30)

    private fun collect() {
        val now = Instant.now()
        createScan(BillingProvider.FAKE, now - Duration.ofHours(1), now)
        collectionTick()
    }
}
