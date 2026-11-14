package com.heymoa.billing.application

import com.heymoa.auth.application.WithdrawAccountService
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 담당자 이탈과 승인 결과의 순서는 root 잠금이 정한다. 이탈이 먼저면 승인 사실만, 결과가 먼저면 지급을 유지한다. */
class HaltBillingOnResponsibleLeftIT(
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val withdrawAccountService: WithdrawAccountService,
    private val methods: PaymentMethodRepository,
    private val resumeBillingSubscriptionService: ResumeBillingSubscriptionService,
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

    /** 리스너는 떠난 원인을 가리지 않는다. 추방·탈퇴(넘기기)도 나가기와 같이 이벤트를 내야 청구가 멈춘다(V03 G14). */
    @Test
    fun `결제자가 추방되면 나가기와 같이 청구가 멈추고 카드 삭제가 예약된다`() {
        val team = scenario.team(admins = 2)
        val before = purchased(team)

        removeWorkspaceMemberService(team.workspaceId, team.adminIds[1], team.adminId)

        assertPayerHalted(team, before.chargeGeneration)
    }

    @Test
    fun `결제자가 관리자를 넘기고 탈퇴하면 나가기와 같이 청구가 멈추고 카드 삭제가 예약된다`() {
        val team = scenario.team()
        val before = purchased(team)

        withdrawAccountService(
            WithdrawAccountService.Command(
                team.adminId,
                "회원 탈퇴",
                mapOf(
                    team.workspaceId to
                        WithdrawAccountService.Decision(WorkspaceWithdrawalDecision.TRANSFER, team.memberId),
                ),
                AccountDeletionReasonCode.OTHER,
                null,
            ),
        )

        assertPayerHalted(team, before.chargeGeneration)
    }

    @Test
    fun `유료 기간에 결제자가 나가면 남은 ADMIN 마다 청구 중단 알림 하나가 가고 멤버와 나간 사람은 받지 않는다`() {
        val team = scenario.team(admins = 3)
        purchased(team)

        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)

        assertThat(stoppedNotified()).containsExactlyInAnyOrder(team.adminIds[1], team.adminIds[2])
        val payload = jdbcTemplate.queryForObject(
            "SELECT payload::text FROM notifications WHERE type = '$BILLING_STOPPED' LIMIT 1",
            String::class.java,
        )
        assertThat(payload).contains(team.workspaceId, team.name)
    }

    @Test
    fun `유료 기간에 결제자가 강등되면 남은 ADMIN 마다 알림 하나가 가고 내려온 본인은 받지 않는다`() {
        val team = scenario.team(admins = 3)
        purchased(team)

        changeWorkspaceMemberRoleService(team.workspaceId, team.adminIds[1], team.adminId, WorkspaceMemberRole.MEMBER)

        assertThat(stoppedNotified()).containsExactlyInAnyOrder(team.adminIds[1], team.adminIds[2])
    }

    @Test
    fun `결제자가 아닌 등록자만 나가면 청구는 그대로이고 그 등록만 닫히며 알리지 않는다`() {
        val team = scenario.team(admins = 2)
        val before = purchased(team)
        val replace = scenario.create(team, userId = team.adminIds[1], purpose = SetupPurpose.REPLACE)

        leaveWorkspaceService(team.workspaceId, team.adminIds[1], team.name)

        val after = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(after.cancelAtPeriodEnd).isFalse()
        assertThat(after.chargeGeneration).isEqualTo(before.chargeGeneration)
        val setup = requireNotNull(setups.findById(replace.setupId))
        assertThat(setup.status).isEqualTo(SetupStatus.CANCELED)
        assertThat(setup.failureCode).isEqualTo(HaltBillingOnResponsibleLeft.RESPONSIBLE_LEFT)
        assertThat(stoppedNotified()).isEmpty()
    }

    /**
     * 카드 교체 발급이 PG 에 가 있는 동안 그 등록자만 나갔다. 청구는 결제자 카드로 그대로 이어지고, 발급된 새 카드는 떠난 사람의 것이라
     * ACTIVE 로 두지 않고 빌링키 삭제를 예약한다 — 떠난 사람의 카드로 청구되지 않는다.
     */
    @Test
    fun `발급 중에 등록자만 나가면 청구는 그대로이고 발급된 카드는 쓰지 않고 지운다`() {
        val team = scenario.team(admins = 2)
        val before = purchased(team)
        val payerMethod = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(before.id)))
        val replace = scenario.create(team, userId = team.adminIds[1], purpose = SetupPurpose.REPLACE)
        pg.nextIssue(ScriptedBillingProvider.Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(team, replace.setupId, team.adminIds[1]) }
        pg.awaitHeld()

        leaveWorkspaceService(team.workspaceId, team.adminIds[1], team.name)
        pg.release()
        submitted.get(10, TimeUnit.SECONDS)

        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.cancelAtPeriodEnd).isFalse()
        assertThat(root.chargeGeneration).isEqualTo(before.chargeGeneration)
        assertThat(
            requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id))).id,
        ).isEqualTo(payerMethod.id)
        val setup = requireNotNull(setups.findById(replace.setupId))
        assertThat(setup.status).isEqualTo(SetupStatus.ISSUED)
        val leftCard = requireNotNull(methods.findById(requireNotNull(setup.issuedMethodId)))
        assertThat(leftCard.payerUserId).isEqualTo(team.adminIds[1])
        assertThat(leftCard.keyDeletionRequestedAt).isNotNull()
    }

    /** 남은 ADMIN 이 카드를 다시 등록하면 결제자가 되고 재개할 수 있다. 그 뒤 다시 멈추면 새 중단이라 한 건 더 간다. */
    @Test
    fun `재개한 뒤 다시 청구가 멈추면 알림이 한 건 더 간다`() {
        val team = scenario.team(admins = 3)
        purchased(team)
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        val successor = team.adminIds[1]
        val replace = scenario.create(team, userId = successor, purpose = SetupPurpose.REPLACE)
        scenario.submit(team, replace.setupId, successor)
        val halted = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        resumeBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, successor, "resume-1", halted.version),
        )

        changeWorkspaceMemberRoleService(team.workspaceId, team.adminIds[2], successor, WorkspaceMemberRole.MEMBER)

        assertThat(stoppedNotified()).containsExactlyInAnyOrder(successor, team.adminIds[2], team.adminIds[2])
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
    fun `결제자가 나간 뒤에는 아직 안 보낸 갱신 승인을 PG 로 보내지 않고 청구 중단으로 닫는다`() {
        val team = scenario.team(admins = 2)
        val (pending, due) = pendingRenewal(team)

        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        runBillingTickService(due)

        assertHaltedBeforeDispatch(pending)
    }

    @Test
    fun `공간이 삭제된 뒤에는 아직 안 보낸 갱신 승인을 PG 로 보내지 않고 청구 중단으로 닫는다`() {
        val team = scenario.team()
        val (pending, due) = pendingRenewal(team)

        deleteWorkspaceService(team.adminId, team.workspaceId, team.name)
        runBillingTickService(due)

        assertHaltedBeforeDispatch(pending)
        // 공간 삭제는 알릴 관리자가 없다(APP-1588)
        assertThat(stoppedNotified()).isEmpty()
    }

    @Test
    fun `결제자가 나가면 다른 ADMIN 이 그 전에 연 카드 교체 등록도 닫혀 제출해도 PG 로 보내지 않는다`() {
        val team = scenario.team(admins = 2)
        purchased(team)
        val replace = scenario.create(team, userId = team.adminIds[1], purpose = SetupPurpose.REPLACE)
        val issuesBefore = pg.issueRequests.get()

        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        val view = scenario.submit(team, replace.setupId, team.adminIds[1])

        val setup = requireNotNull(setups.findById(replace.setupId))
        assertThat(view.setupStatus).isEqualTo(SetupStatus.CANCELED)
        assertThat(pg.issueRequests.get()).isEqualTo(issuesBefore)
        assertThat(setup.failureCode).isEqualTo(HaltBillingOnResponsibleLeft.RESPONSIBLE_LEFT)
    }

    private fun purchased(team: BillingScenario.Team): Subscription {
        scenario.completed(team)
        runBillingTickService()
        return requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
    }

    private fun assertPayerHalted(team: BillingScenario.Team, generationBefore: Long) {
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(root.cancelAtPeriodEnd).isTrue()
        assertThat(root.chargeGeneration).isGreaterThan(generationBefore)
        assertThat(methods.findActiveBySubscriptionId(requireNotNull(root.id))).isNull()
        assertThat(methods.findAllBySubscriptionId(requireNotNull(root.id)).single().keyDeletionRequestedAt).isNotNull()
    }

    /** 첫 구매를 끝내고 기간 끝에 갱신을 열어 갱신 승인 시도가 아직 안 보낸 PENDING 으로 남은 상태. (시도 id, 실행 tick 시각) */
    private fun pendingRenewal(team: BillingScenario.Team): Pair<String, Instant> {
        scenario.completed(team)
        runBillingTickService()
        val end = requireNotNull(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).currentPeriod).end
        runBillingRenewalTickService(end)
        val pending = jdbcTemplate.queryForObject(
            "SELECT id FROM billing_payment_attempts WHERE status = 'PENDING'",
            String::class.java,
        )
        return requireNotNull(pending) to end + Duration.ofSeconds(1)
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
        assertThat(pg.sentCancels.single().orderId).isEqualTo(attempt.orderId)
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.FREE)
        // 유료 기간이 아닌 중단은 알리지 않는다(APP-1588)
        assertThat(stoppedNotified()).isEmpty()
    }

    private fun onlyAttempt(): PaymentAttempt = requireNotNull(
        attempts.findById(
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_payment_attempts",
                String::class.java,
            ).single().let(::requireNotNull),
        ),
    )

    private fun stoppedNotified(): List<String> = jdbcTemplate.queryForList(
        "SELECT user_id FROM notifications WHERE type = '$BILLING_STOPPED'",
        String::class.java,
    ).filterNotNull()

    private companion object {
        const val CHARGE_HALTED = "CHARGE_HALTED"
        const val BILLING_STOPPED = "SUBSCRIPTION_BILLING_STOPPED"
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
