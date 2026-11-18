package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Cancel
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.workspace.application.LeaveWorkspaceService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class CancelRefundHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val enforced: EnforcedBillingWorkspaces,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `취소 응답을 잃은 보상 환불은 UNKNOWN 이 되고 복구 tick 이 조회로 확정한다`() {
        val (team, start) = compensated(Cancel.LOSE_RESPONSE)
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(onlyRefund().errorCode).isNull()
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(pg.cancels).hasSize(1)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.FREE)
    }

    @Test
    fun `조회 한도로 수동 확인이 선 결과 불명 환불도 조회가 취소를 확정하면 수동 확인을 내린다`() {
        val (_, start) = compensated(Cancel.LOSE_RESPONSE)
        jdbcTemplate.update("UPDATE billing_refunds SET requires_manual_review = true WHERE id = ?", onlyRefund().id)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(onlyRefund().requiresManualReview).isFalse()
    }

    @Test
    fun `취소 불명 뒤 조회가 아직 취소가 아니면 다시 보내고 이미 취소를 조회로 확정해 환불 효과는 하나다`() {
        val (_, start) = compensated(Cancel.LOSE_RESPONSE)
        val original = onlyAttempt()
        pg.cancelLookupVisible = false
        pg.onFindCancel = { pg.cancelLookupVisible = true }

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(pg.cancelRequests.get()).isEqualTo(2)
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(pg.cancels).hasSize(1)
        assertThat(count("billing_refunds")).isEqualTo(1)
        val keys =
            pg.sentCancels.map { it.orderId to it.approvedAt } + pg.sentFindCancels.map { it.orderId to it.approvedAt }
        assertThat(keys.distinct()).containsExactly(original.orderId to requireNotNull(original.approvedAt))
        assertThat(original.approvedAt).isCloseTo(pg.approvals.values.single().approvedAt, within(1, ChronoUnit.MILLIS))
    }

    @Test
    fun `수동 확인이 선 환불은 조회가 못 찾아도 취소를 다시 보내지 않고 결과 불명으로 남는다`() {
        val (_, start) = compensated(Cancel.LOSE_RESPONSE)
        pg.cancelLookupVisible = false
        jdbcTemplate.update("UPDATE billing_refunds SET requires_manual_review = true WHERE id = ?", onlyRefund().id)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)
        assertThat(onlyRefund().requiresManualReview).isTrue()
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
    }

    @Test
    fun `조회에 끝내 안 보이는 취소는 다시 보내도 효과는 하나이고 결과 불명으로 남는다`() {
        val (_, start) = compensated(Cancel.LOSE_RESPONSE)
        pg.cancelLookupVisible = false

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)
        assertThat(pg.cancelRequests.get()).isEqualTo(2)
        assertThat(pg.cancels).hasSize(1)
    }

    @Test
    fun `PG 의 거래 번호가 기록된 결제 키와 다르면 취소를 보내지 않고 복구 조회가 그 거래의 취소를 봐도 환불을 닫지 않는다`() {
        val team = scenario.team(admins = 2)
        val start = Instant.now()
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService(Instant.now().coerceAtLeast(start)) }
        pg.awaitHeld()
        val (effect, approved) = pg.approvals.entries.single().toPair()
        pg.approvals[effect] = approved.copy(paymentKey = "pay-other")
        pg.cancels[ScriptedBillingProvider.CancelEffect(effect.orderId, effect.amountKrw)] =
            CancelCompleted("tx-other", start)
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        pg.release()
        tick.get(20, TimeUnit.SECONDS)
        assertThat(onlyAttempt().paymentKey).isEqualTo(approved.paymentKey)
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(pg.cancels.values.map { it.transactionKey }).containsExactly("tx-other")
    }

    @Test
    fun `리스가 지나 둘째 작업자가 겹쳐도 취소 효과는 하나이고 두 결과 TX 가 root 잠금에 줄 서도 한 번만 반영한다`() {
        val team = scenario.team(admins = 2)
        val start = Instant.now()
        val first = compensating(team, start, Cancel.HOLD)
        pg.awaitCancelHeld()
        val refund = onlyRefund()
        assertThat(refund.status).isEqualTo(RefundStatus.PROCESSING)

        val second = transactionTemplate.execute {
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                refund.subscriptionId,
            )
            val second = CompletableFuture.supplyAsync { recoverBillingTickService(start + Duration.ofMinutes(3)) }
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
            pg.releaseCancel()
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
            second
        }
        requireNotNull(second).get(20, TimeUnit.SECONDS)
        first.get(20, TimeUnit.SECONDS)

        val settled = onlyRefund()
        assertThat(settled.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(pg.cancels).hasSize(1)
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
    }

    @Test
    fun `늦게 돌아온 환불 결과는 그 사이 새로 산 구독의 root 와 지급을 건드리지 않는다`() {
        val team = scenario.team(admins = 2)
        val start = Instant.now()
        val first = compensating(team, start, Cancel.HOLD)
        pg.awaitCancelHeld()
        recoverBillingTickService(start + Duration.ofMinutes(3))
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        scenario.completed(team, team.adminIds[1])
        runBillingTickService(start + Duration.ofMinutes(4))
        val resubscribed = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(resubscribed.status).isEqualTo(SubscriptionStatus.ACTIVE)

        pg.releaseCancel()
        first.get(20, TimeUnit.SECONDS)

        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(root.currentPaidCycleId).isEqualTo(resubscribed.currentPaidCycleId)
        val paid = attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(paid.id))?.status).isEqualTo(GrantStatus.ACTIVE)
        assertThat(pg.cancels).hasSize(1)
        assertThat(onlyRefund().requiresManualReview).isFalse()
    }

    @Test
    fun `보상 환불이 정해지지 않은 동안 새 구매를 막고 취소가 끝나면 다시 살 수 있다`() {
        val (team, start) = compensated(Cancel.LOSE_RESPONSE)
        val admin = team.adminIds[1]

        assertThatThrownBy { scenario.create(team, admin) }.isInstanceOf(BillingInProgressException::class.java)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(scenario.create(team, admin).created).isTrue()
    }

    @Test
    fun `집행 목록에서 빠진 공간이라도 보상 환불은 돈을 돌려준다`() {
        val team = scenario.team(admins = 2)
        enforced.enforce(OTHER_WORKSPACE_ID)
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService(Instant.now()) }
        pg.awaitHeld()
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        enforced.release(team.workspaceId)
        pg.release()
        tick.get(20, TimeUnit.SECONDS)

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(pg.cancels).hasSize(1)
    }

    private fun compensated(vararg cancel: Cancel): Pair<BillingScenario.Team, Instant> {
        val team = scenario.team(admins = 2)
        val start = Instant.now()
        compensating(team, start, *cancel).get(20, TimeUnit.SECONDS)
        val attempt = onlyAttempt()
        assertThat(attempt.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(onlyRefund().origin).isEqualTo(RefundOrigin.COMPENSATION)
        assertThat(count("billing_entitlement_grants")).isZero()
        return team to start
    }

    private fun compensating(
        team: BillingScenario.Team,
        start: Instant,
        vararg cancel: Cancel,
    ): CompletableFuture<Int> {
        pg.nextCharge(Charge.HOLD)
        pg.nextCancel(*cancel)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService(Instant.now().coerceAtLeast(start)) }
        pg.awaitHeld()
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        pg.release()
        return tick
    }

    private fun onlyAttempt(): PaymentAttempt = requireNotNull(
        attempts.findById(
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_payment_attempts",
                String::class.java,
            ).first().let(::requireNotNull),
        ),
    )

    private fun onlyRefund(): Refund = requireNotNull(
        refunds.findById(
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_refunds",
                String::class.java,
            ).single().let(::requireNotNull),
        ),
    )

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
