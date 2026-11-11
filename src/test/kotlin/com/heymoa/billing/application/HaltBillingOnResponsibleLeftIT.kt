package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 담당자 이탈과 승인 결과의 순서는 root 잠금이 정한다. 이탈이 먼저면 승인 사실만, 결과가 먼저면 지급을 유지한다. */
class HaltBillingOnResponsibleLeftIT(
    private val runBillingTickService: RunBillingTickService,
    private val retryBillingPaymentService: RetryBillingPaymentService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val subscriptions: SubscriptionRepository,
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val refunds: RefundRepository,
    private val cycles: CycleRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `담당자가 나간 것이 승인 결과보다 먼저 커밋되면 지급 없이 승인 사실을 남기고 보상 취소로 돈을 돌려준다`() {
        val team = scenario.team(admins = 2)
        haltDuringCharge(team) { leaveWorkspaceService(team.workspaceId, team.adminId, team.name) }

        assertCompensationRequired(team)
    }

    @Test
    fun `담당자가 강등된 것이 승인 결과보다 먼저 커밋되면 지급 없이 승인 사실을 남기고 보상 취소로 돈을 돌려준다`() {
        val team = scenario.team(admins = 2)
        haltDuringCharge(team) {
            changeWorkspaceMemberRoleService(
                team.workspaceId,
                team.adminIds[1],
                team.adminId,
                WorkspaceMemberRole.MEMBER,
            )
        }

        assertCompensationRequired(team)
    }

    @Test
    fun `공간 삭제가 승인 결과보다 먼저 커밋되면 지급 없이 멤버·공간이 없어도 보상 취소가 끝까지 가고 새 권한 반영이 막힌다`() {
        val team = scenario.team()
        haltDuringCharge(team) { deleteWorkspaceService(team.adminIds[0], team.workspaceId, team.name) }

        assertCompensationRequired(team)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).acceptNewGrants).isFalse()
    }

    @Test
    fun `승인 결과가 먼저 커밋됐으면 담당자가 나가도 지급은 유지되고 자동 갱신만 멈춘다`() {
        val team = scenario.team(admins = 2)
        scenario.completed(team)
        runBillingTickService()

        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)

        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(root.cancelAtPeriodEnd).isTrue()
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(onlyAttempt().id))?.status)
            .isEqualTo(GrantStatus.ACTIVE)
    }

    @Test
    fun `담당자가 아닌 멤버가 나가면 청구를 멈추지 않는다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val before = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))

        leaveWorkspaceService(team.workspaceId, team.memberId, team.name)

        val after = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(after.chargeGeneration).isEqualTo(before.chargeGeneration)
        assertThat(after.cancelAtPeriodEnd).isFalse()
    }

    @Test
    fun `등록자가 강등되면 시작 전 등록이 닫힌다`() {
        val team = scenario.team(admins = 2)
        val created = scenario.create(team)

        changeWorkspaceMemberRoleService(team.workspaceId, team.adminIds[1], team.adminId, WorkspaceMemberRole.MEMBER)

        assertThat(requireNotNull(setups.findById(created.setupId)).status).isEqualTo(SetupStatus.CANCELED)
    }

    @Test
    fun `결제자가 나간 뒤에는 재결제로 만든 아직 안 보낸 승인을 PG 로 보내지 않고 청구 중단으로 닫는다`() {
        val team = scenario.team(admins = 2)
        val retried = pendingRetry(team)

        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        runBillingTickService()

        assertHaltedBeforeDispatch(retried)
    }

    @Test
    fun `공간이 삭제된 뒤에는 재결제로 만든 아직 안 보낸 승인을 PG 로 보내지 않고 청구 중단으로 닫는다`() {
        val team = scenario.team()
        val retried = pendingRetry(team)

        deleteWorkspaceService(team.adminId, team.workspaceId, team.name)
        runBillingTickService()

        assertHaltedBeforeDispatch(retried)
    }

    @Test
    fun `등록자가 나간 뒤에는 아직 보내지 않은 카드 발급을 PG 로 보내지 않고 등록을 닫는다`() {
        val team = scenario.team(admins = 2)
        val setupId = scenario.completed(team)
        assertThat(requireNotNull(setups.findById(setupId)).status).isEqualTo(SetupStatus.ISSUING)

        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        runBillingTickService()

        val setup = requireNotNull(setups.findById(setupId))
        assertThat(pg.issueRequests.get()).isZero()
        assertThat(setup.status).isEqualTo(SetupStatus.CANCELED)
        assertThat(setup.failureCode).isEqualTo(CHARGE_HALTED)
        assertThat(count("billing_payment_attempts")).isZero()
    }

    /** 첫 승인이 확정 거절된 뒤 결제자 본인이 재결제를 요청해 A2 가 PENDING 으로 남은 상태. */
    private fun pendingRetry(team: BillingScenario.Team): String {
        pg.nextCharge(Charge.DECLINE)
        scenario.completed(team)
        runBillingTickService()
        val failed = onlyAttempt()
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        val detail = requireNotNull(getWorkspaceBillingService(team.workspaceId, team.adminId).detail)
        return retryBillingPaymentService(
            RetryBillingPaymentCommand(
                team.workspaceId,
                team.adminId,
                failed.cycleId,
                "retry",
                requireNotNull(failed.id),
                detail.subscriptionVersion,
                requireNotNull(detail.methodVersion),
            ),
        ).attemptId
    }

    private fun assertHaltedBeforeDispatch(attemptId: String) {
        val attempt = requireNotNull(attempts.findById(attemptId))
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(attempt.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(attempt.errorCode).isEqualTo(CHARGE_HALTED)
        assertThat(attempt.firstDispatchedAt).isNull()
        assertThat(count("billing_refunds")).isZero()
        assertThat(pg.cancelRequests.get()).isZero()
    }

    /** 승인이 PG 에서 효과를 남기고 응답이 붙들린 사이에 [halt] 를 커밋한 뒤 응답을 풀어 준다. */
    private fun haltDuringCharge(team: BillingScenario.Team, halt: () -> Unit) {
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService(Instant.now()) }
        pg.awaitHeld()
        halt()
        pg.release()
        tick.get(20, TimeUnit.SECONDS)
    }

    /** 같은 tick 에서 승인 결과 TX 가 보상 환불 의도를 남기고, 이어서 환불 worker 가 취소를 끝낸다. */
    private fun assertCompensationRequired(team: BillingScenario.Team) {
        val attempt = onlyAttempt()
        assertThat(attempt.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(attempt.paymentKey).isNotNull()
        // 돈은 보상 환불이 돌려주므로 수동 확인으로 새 구매를 막지 않는다
        assertThat(attempt.requiresManualReview).isFalse()
        assertThat(attempt.errorCode).isEqualTo(PaymentAttempt.COMPENSATION_REQUIRED)
        assertThat(count("billing_entitlement_grants")).isZero()
        val refund = requireNotNull(refunds.findEffectSlotByAttemptId(requireNotNull(attempt.id)))
        assertThat(refund.origin).isEqualTo(RefundOrigin.COMPENSATION)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.amountKrw).isEqualTo(attempt.amountKrw)
        assertThat(pg.cancels).hasSize(1)
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
        assertThat(pg.sentCancels.single().paymentKey).isEqualTo(attempt.paymentKey)
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.FREE)
    }

    private fun onlyAttempt(): PaymentAttempt = requireNotNull(
        attempts.findById(
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_payment_attempts",
                String::class.java,
            ).single().let(::requireNotNull),
        ),
    )

    private companion object {
        const val CHARGE_HALTED = "CHARGE_HALTED"
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
