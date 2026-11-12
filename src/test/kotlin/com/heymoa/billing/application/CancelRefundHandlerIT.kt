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

/**
 * 보상 환불(COMPENSATION) worker. 담당자가 승인 응답을 기다리는 사이 나가 늦은 승인이 권한 대신 보상 환불 의도를 남긴 상태에서 시작한다.
 * 취소 HTTP 요청 수와 취소 효과 수를 따로 센다.
 */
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
        // recovery-claim-limit 번 조회하고도 몰라 수동 확인을 세운 상태
        jdbcTemplate.update("UPDATE billing_refunds SET requires_manual_review = true WHERE id = ?", onlyRefund().id)

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(onlyRefund().requiresManualReview).isFalse()
    }

    @Test
    fun `취소 불명 뒤 조회가 아직 취소가 아니면 다시 보내고 이미 취소를 조회로 확정해 환불 효과는 하나다`() {
        val (_, start) = compensated(Cancel.LOSE_RESPONSE)
        val original = onlyAttempt()
        // 첫 조회 때는 PG 가 취소를 아직 못 보여 준다. 다시 보낸 취소가 「이미 취소」를 받을 때는 보인다
        pg.cancelLookupVisible = false
        pg.onFindCancel = { pg.cancelLookupVisible = true }

        recoverBillingTickService(start + Duration.ofMinutes(5))

        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(pg.cancelRequests.get()).isEqualTo(2)
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(pg.cancels).hasSize(1)
        assertThat(count("billing_refunds")).isEqualTo(1)
        // 취소·취소 조회는 원 승인의 주문번호와 PG 승인 시각으로 찾는다
        val keys =
            pg.sentCancels.map { it.orderId to it.approvedAt } + pg.sentFindCancels.map { it.orderId to it.approvedAt }
        assertThat(keys.distinct()).containsExactly(original.orderId to requireNotNull(original.approvedAt))
        assertThat(original.approvedAt).isCloseTo(pg.approvals.values.single().approvedAt, within(1, ChronoUnit.MILLIS))
    }

    @Test
    fun `수동 확인이 선 환불은 조회가 못 찾아도 취소를 다시 보내지 않고 결과 불명으로 남는다`() {
        val (_, start) = compensated(Cancel.LOSE_RESPONSE)
        pg.cancelLookupVisible = false
        // recovery-claim-limit 번 조회하고도 몰라 수동 확인을 세운 상태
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
    fun `리스가 지나 둘째 작업자가 겹쳐도 취소 효과는 하나이고 두 결과 TX 가 root 잠금에 줄 서도 한 번만 반영한다`() {
        val team = scenario.team(admins = 2)
        val start = Instant.now()
        // 첫 작업자는 취소 효과를 남기고 응답을 붙든다
        val first = compensating(team, start, Cancel.HOLD)
        pg.awaitCancelHeld()
        val refund = onlyRefund()
        assertThat(refund.status).isEqualTo(RefundStatus.PROCESSING)

        // root 를 쥔 동안 둘째 작업자(리스 만료 뒤 복구)와 첫 작업자의 결과 TX 가 함께 줄을 선다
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
        // 첫 작업자가 PG 응답을 받은 채 멈춘 사이, 둘째 작업자가 조회로 환불을 확정한다
        recoverBillingTickService(start + Duration.ofMinutes(3))
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        // 남은 ADMIN 이 정상 재구독한다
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

        assertThat(scenario.create(team, admin).registration).isNotNull()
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

    /** 승인을 붙든 사이 담당자가 나가 늦은 승인이 보상 환불을 남긴다. 그 tick 이 끝나기를 기다린다. */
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

    /** [compensated] 와 같지만 tick 을 기다리지 않는다(취소 HOLD 용). */
    private fun compensating(
        team: BillingScenario.Team,
        start: Instant,
        vararg cancel: Cancel,
    ): CompletableFuture<Int> {
        pg.nextCharge(Charge.HOLD)
        pg.nextCancel(*cancel)
        scenario.completed(team)
        // 등록의 실행 예정 시각은 complete 시각이라 [start] 가 아니라 지금으로 돈다. [start] 는 그보다 앞서 리스 계산의 기준만 된다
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
