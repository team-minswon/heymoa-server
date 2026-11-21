package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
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
import com.heymoa.shared.infra.BillingCollectionProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.CancelEffect
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedTransactionSource
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.concurrent.onNewThread
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ApplyRemoteTransactionsHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val operators: Operators,
    private val collectTransactions: CollectTransactionsService,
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
    private val collection: BillingCollectionProperties,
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

        recoverBillingChargeTickService(Instant.now() + Duration.ofHours(1))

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
        recoverBillingChargeTickService(Instant.now() + Duration.ofHours(1))
        assertThat(attemptOf(attempt).status).isEqualTo(AttemptStatus.SUCCEEDED)
        val finds = pg.findRequests.get()

        collectionTick(Instant.now() + Duration.ofHours(1))

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.ALREADY_SETTLED, 2))
        assertThat(pg.findRequests.get()).isEqualTo(finds)
        assertThat(paidGrants()).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
    }

    @Test
    fun `망취소 의도가 남은 결과 불명 시도를 대사가 승인으로 확정하면 권한 없이 보상 환불로 닫는다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET net_cancel_requested_at = now() WHERE id = ?",
            attempt.id,
        )

        collect()

        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.errorCode).isEqualTo(PaymentAttempt.COMPENSATION_REQUIRED)
        assertThat(paidGrants()).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(requireNotNull(refunds.findEffectSlotByAttemptId(requireNotNull(attempt.id))).origin)
            .isEqualTo(RefundOrigin.COMPENSATION)
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    @Test
    fun `PG 에서 직접 전액 취소한 결과 불명 갱신을 대사가 승인 행과 취소 행으로 확정하면 구독을 연장하지 않고 보상 환불로 닫고 새 주문번호로 다시 청구한다`() {
        val team = scenario.team()
        val first = purchase(team)
        val before = rootOf(team)
        val end = requireNotNull(before.currentPeriod).end
        pg.clock = Clock.fixed(end + Duration.ofSeconds(1), ZoneOffset.UTC)
        pg.nextCharge(Charge.LOSE_RESPONSE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewal = attempts.findAllByCycleId(
            requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(before.id))?.id),
        )
            .single()
        assertThat(renewal.status).isEqualTo(AttemptStatus.UNKNOWN)
        val approved = pg.approvals.entries.single { it.key.orderId == renewal.orderId }.value
        val cancel = externalCancel(renewal, "tx-ext-renewal")
        source.add("t1", recent(), "DONE", renewal.amountKrw, approved.paymentKey, renewal.orderId)
        source.add(
            cancel,
            recent() + Duration.ofMinutes(1),
            "CANCELED",
            renewal.amountKrw,
            approved.paymentKey,
            renewal.orderId,
        )

        collect()
        collectionTick(Instant.now() + Duration.ofHours(1))

        val closed = attemptOf(renewal)
        assertThat(closed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(closed.errorCode).isEqualTo(ApplyChargeResultHandler.NET_CANCELED)
        assertThat(requireNotNull(refunds.findLatestByAttemptId(requireNotNull(renewal.id))).reasonCode)
            .isEqualTo("CANCELED_AT_PG")
        assertThat(requireNotNull(cycles.findById(renewal.cycleId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(rootOf(team).currentPeriod).isEqualTo(before.currentPeriod)
        assertThat(rootOf(team).currentPaidCycleId).isEqualTo(first.cycleId)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(renewal.id))).isNull()
        assertThat(attempts.findAllByCycleId(renewal.cycleId).single { it.id != renewal.id }.status)
            .isEqualTo(AttemptStatus.PENDING)
        assertThat(closed.requiresManualReview).isFalse()
        assertThat(count("billing_refunds WHERE payment_attempt_id = '${renewal.id}'")).isEqualTo(1)
        assertThat(row("t1").status).isEqualTo(RemoteTransactionStatus.APPLIED)
        assertThat(row(cancel).status).isEqualTo(RemoteTransactionStatus.APPLIED)
    }

    @Test
    fun `거절로 닫은 시도의 목록 승인은 단건 조회로 승인 사실을 남기고 보상 환불을 걸어 적용 완료로 닫는다`() {
        val team = scenario.team()
        val attempt = declinedPurchase(team)
        lateApprovalAtPg(attempt)
        source.add("t1", recent(), "DONE", attempt.amountKrw, LATE_KEY, attempt.orderId)

        collect()

        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(settled.errorCode).isEqualTo(attempt.errorCode)
        assertThat(settled.paymentKey).isEqualTo(LATE_KEY)
        assertThat(settled.requiresManualReview).isFalse()
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(attempt.id)))
        assertThat(refund.origin).isEqualTo(RefundOrigin.COMPENSATION)
        assertThat(refund.reasonCode).isEqualTo("APPROVED_AFTER_DECLINE")
        assertThat(paidGrants()).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    @Test
    fun `운영자가 PG 에서 직접 취소한 거절 시도는 취소 행이 먼저 집혀 미뤄져도 승인 반영 뒤 닫히고 수동 확인 없이 환불 효과 하나다`() {
        val team = scenario.team()
        val attempt = declinedPurchase(team)
        lateApprovalAtPg(attempt)
        val cancel = externalCancel(attempt, "tx-operator")
        source.add(cancel, recent() + Duration.ofMinutes(1), "CANCELED", attempt.amountKrw, LATE_KEY, attempt.orderId)

        collect()
        assertThat(row(cancel).status).isEqualTo(RemoteTransactionStatus.PENDING_APPLY)
        assertThat(attemptOf(attempt).approvedAt).isNull()

        source.add("t1", recent(), "DONE", attempt.amountKrw, LATE_KEY, attempt.orderId)
        collect()
        collectionTick(Instant.now() + Duration.ofHours(1))

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
        assertThat(row(cancel)).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 2))
        assertLateCancelSettled(team, attempt, cancel)
    }

    @Test
    fun `운영자가 PG 에서 직접 취소한 거절 시도는 승인 행이 먼저 닫히면 다음 대사의 취소 행도 그 환불로 닫는다`() {
        val team = scenario.team()
        val attempt = declinedPurchase(team)
        lateApprovalAtPg(attempt)
        val cancel = externalCancel(attempt, "tx-operator")
        source.add("t1", recent(), "DONE", attempt.amountKrw, LATE_KEY, attempt.orderId)
        collect()
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))

        source.add(cancel, recent() + Duration.ofMinutes(1), "CANCELED", attempt.amountKrw, LATE_KEY, attempt.orderId)
        collect()

        assertThat(row(cancel)).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
        assertLateCancelSettled(team, attempt, cancel)
    }

    private fun declinedPurchase(team: BillingScenario.Team): PaymentAttempt {
        pg.nextCharge(Charge.DECLINE)
        return purchase(team).also { assertThat(it.status).isEqualTo(AttemptStatus.FAILED) }
    }

    private fun lateApprovalAtPg(attempt: PaymentAttempt) {
        pg.approvals[ScriptedBillingProvider.Effect(attempt.orderId, attempt.amountKrw)] =
            ChargeApproved(LATE_KEY, Instant.now(), attempt.amountKrw)
    }

    private fun assertLateCancelSettled(team: BillingScenario.Team, attempt: PaymentAttempt, cancel: String) {
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(attempt.id)))
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.remoteTransactionKey).isEqualTo(cancel)
        assertThat(refund.reasonCode).isEqualTo("CANCELED_AT_PG")
        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(pg.cancelRequests.get()).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
    }

    @Test
    fun `자동 조회가 1시간에 멈춘 결과 불명 시도도 대사가 목록의 승인을 단건 조회로 확정한다`() {
        val team = scenario.team()
        val attempt = unknownPurchase(team)
        pg.lookupVisible = false
        recoverBillingChargeTickService(requireNotNull(attempt.firstDispatchedAt) + Duration.ofHours(1))
        val stopped = attemptOf(attempt)
        assertThat(stopped.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(stopped.nextAttemptAt).isNull()
        assertThat(stopped.requiresManualReview).isTrue()

        pg.lookupVisible = true
        collect()

        val settled = attemptOf(attempt)
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(paidGrants()).isEqualTo(1)
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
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
                jdbcTemplate.queryForList(
                    "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                    attempt.subscriptionId,
                )
            },
            blocked = { collectionTick(at) },
            beforeCommit = {
                second =
                    onNewThread {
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

        val old = onNewThread { collectionTick(at) }
        check(oldHeld.await(10, TimeUnit.SECONDS))
        collectionTick(at + Duration.ofMinutes(10))
        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.PENDING_APPLY, null, 3))
        pg.lookupVisible = true
        releaseOld.countDown()
        old.get(10, TimeUnit.SECONDS)

        assertThat(row("t1")).isEqualTo(Row(RemoteTransactionStatus.PENDING_APPLY, null, 3))
        assertThat(attemptOf(attempt).status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(paidGrants()).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.FREE)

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
    fun `단건 취소 조회의 거래 번호가 우리 결제 키와 다르면 그 취소로 환불을 닫지 않고 권한과 구독을 그대로 둔다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        pg.approvals.replaceAll { _, approved -> approved.copy(paymentKey = "pay-other") }
        externalCancel(attempt, "tx-ext-1")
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

        assertThat(count("billing_refunds")).isZero()
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(pg.cancelRequests.get()).isZero()
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(row("tx-ext-1").status).isNotEqualTo(RemoteTransactionStatus.APPLIED)
    }

    @Test
    fun `맞춘 승인이 며칠 뒤 같은 날짜 목록에 전액 취소로 나타나도 창 안이면 환불로 반영하고 권한을 거둔다`() {
        val team = scenario.team()
        val attempt = purchase(team)
        val approvedAt = recent()
        source.add("t1", approvedAt, "DONE", attempt.amountKrw, attempt.paymentKey, attempt.orderId)
        collect()
        assertThat(row("t1").status).isEqualTo(RemoteTransactionStatus.MATCHED)

        val cancel = externalCancel(attempt, "tx-ext-late")
        source.add(
            "tx-ext-late",
            approvedAt + Duration.ofMinutes(1),
            "CANCELED",
            attempt.amountKrw,
            attempt.paymentKey,
            attempt.orderId,
        )
        val later = Clock.offset(Clock.systemUTC(), Duration.ofDays(collection.days - 2L))
        collectTransactions(later)
        collectionTick(later)

        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(attempt.id)))
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.remoteTransactionKey).isEqualTo(cancel)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.status,
        ).isEqualTo(GrantStatus.REVOKED)
        assertThat(row("t1").status).isEqualTo(RemoteTransactionStatus.MATCHED)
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
        val requested = requestOperatorRefundService(
            RequestOperatorRefundCommand(
                team.adminId.also(operators::allow),
                requireNotNull(attempt.id),
                "문의로 환불",
                "refund-1",
            ),
        )
        assertThat(requireNotNull(refunds.findById(requested.refundId)).status).isEqualTo(RefundStatus.PENDING)
        val cancel = externalCancel(attempt, "tx-ext-2")
        source.add("tx-ext-2", recent(), "CANCELED", attempt.amountKrw, attempt.paymentKey, attempt.orderId)

        collect()
        runBillingTickService()

        val refund = requireNotNull(refunds.findById(requested.refundId))
        assertThat(refund.origin).isEqualTo(RefundOrigin.OPERATOR)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.remoteTransactionKey).isEqualTo(cancel)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(pg.cancelRequests.get()).isZero()
        assertThat(pg.cancels).hasSize(1)
        assertThat(rootOf(team).status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(row("tx-ext-2")).isEqualTo(Row(RemoteTransactionStatus.APPLIED, RemoteApplyCode.EFFECT_APPLIED, 1))
    }

    private companion object {
        const val LATE_KEY = "pay-late"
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

    private fun unknownPurchase(team: BillingScenario.Team): PaymentAttempt {
        pg.nextCharge(Charge.LOSE_RESPONSE)
        val attempt = purchase(team)
        assertThat(attempt.status).isEqualTo(AttemptStatus.UNKNOWN)
        val approved = pg.approvals.values.single()
        source.add("t1", recent(), "DONE", attempt.amountKrw, approved.paymentKey, attempt.orderId)
        return attempt
    }

    private fun externalCancel(attempt: PaymentAttempt, transactionKey: String): String {
        pg.cancels[CancelEffect(attempt.orderId, attempt.amountKrw)] =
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

    private fun recent(): Instant = ScriptedTransactionSource.closedDay()

    private fun collect() {
        collectTransactions()
        collectionTick()
    }
}
