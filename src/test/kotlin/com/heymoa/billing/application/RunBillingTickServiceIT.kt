package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.runConcurrently
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class RunBillingTickServiceIT(
    private val runBillingTickService: RunBillingTickService,
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val retryBillingPaymentService: RetryBillingPaymentService,
    private val getMyBillingSetupService: GetMyBillingSetupService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `complete 를 여러 번 동시에 불러도 cycle·시도는 하나이고 tick 만으로 승인과 지급 하나가 된다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        scenario.authorize(created)
        val command = CompleteBillingSetupCommand(team.workspaceId, team.adminId, created.setupId)

        runConcurrently({ completeBillingSetupService(command) }, { completeBillingSetupService(command) })
            .forEach { assertThat(it.isSuccess).isTrue() }
        completeBillingSetupService(command)
        assertThat(count("billing_cycles")).isEqualTo(1)
        assertThat(count("billing_payment_attempts")).isZero()

        runBillingTickService()

        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
        assertThat(onlyAttempt(root.id).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(count("billing_entitlement_grants")).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        val status = getMyBillingSetupService(team.adminId, created.setupId)
        assertThat(status.stage).isEqualTo(SetupStage.COMPLETED)
        assertThat(status.paidPeriod?.start).isEqualTo(root.currentPeriod?.start)
    }

    @Test
    fun `확정 거절이면 root 는 FREE 이고 같은 cycle 의 새 시도로 다시 결제하며 같은 키 재전송은 같은 시도다`() {
        val team = scenario.team()
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        val setupId = scenario.completed(team)

        runBillingTickService()

        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val cycle = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        val failed = onlyAttempt(root.id)
        assertThat(root.status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(cycle.status).isEqualTo(CycleStatus.OPEN)
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(count("billing_entitlement_grants")).isZero()
        assertThat(getMyBillingSetupService(team.adminId, setupId).status).isEqualTo(SetupProgress.DECLINED)

        val detail = requireNotNull(getWorkspaceBillingService(team.workspaceId, team.adminId).detail)
        val retry = RetryBillingPaymentCommand(
            team.workspaceId,
            team.adminId,
            requireNotNull(cycle.id),
            "retry-1",
            requireNotNull(failed.id),
            detail.subscriptionVersion,
            requireNotNull(detail.methodVersion),
        )
        val a2 = retryBillingPaymentService(retry)
        val again = retryBillingPaymentService(retry)

        assertThat(again.attemptId).isEqualTo(a2.attemptId)
        assertThat(a2.cycleId).isEqualTo(cycle.id)
        assertThat(a2.attemptNumber).isEqualTo(2)
        val second = requireNotNull(attempts.findById(a2.attemptId))
        assertThat(second.orderId).isNotEqualTo(failed.orderId)
        assertThat(second.idempotencyKey).isNotEqualTo(failed.idempotencyKey)

        runBillingTickService()

        assertThat(requireNotNull(attempts.findById(a2.attemptId)).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
        // 원 등록의 결과는 여전히 A1 이다
        assertThat(getMyBillingSetupService(team.adminId, setupId).originAttempt?.attemptId).isEqualTo(failed.id)
    }

    private fun onlyAttempt(subscriptionId: String?) = attempts.findAllByCycleId(
        jdbcTemplate.queryForList(
            "SELECT id FROM billing_cycles WHERE subscription_id = ?",
            String::class.java,
            subscriptionId,
        )
            .single().let(::requireNotNull),
    ).single()

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
