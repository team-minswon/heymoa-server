package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RunBillingTickServiceIT(
    private val runBillingTickService: RunBillingTickService,
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val methods: PaymentMethodRepository,
    private val getMyBillingSetupService: GetMyBillingSetupService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val setups: SetupRepository,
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
    fun `complete 를 여러 번 동시에 불러도 cycle·시도는 하나이고 tick 만으로 승인과 지급 하나가 된다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        scenario.authorize(created)
        val command = CompleteBillingSetupCommand(team.workspaceId, team.adminId, created.setupId)

        // 시작선만 맞추면 순차로 끝나도 통과한다. workspace 를 쥔 채 두 complete 가 그 뒤에 줄 선 것을 확인하고 놓는다
        val pool = Executors.newFixedThreadPool(2)
        try {
            val waiting = transactionTemplate.execute {
                jdbcTemplate.queryForList("SELECT id FROM workspaces WHERE id = ? FOR UPDATE", team.workspaceId)
                val calls = List(2) { pool.submit<Any> { completeBillingSetupService(command) } }
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
                calls
            }
            requireNotNull(waiting).forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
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

    /**
     * 2026-11-11 결정. 첫 구매 승인이 확정 거절되면 같은 결과 TX 에서 그 회차를 닫고(ABANDONED) 카드는 지운다(빌링키 삭제 의도, 수단 REVOKED).
     * 다시 결제하는 길은 없고, 새 카드 등록으로 다시 구매하면 한 번에 된다. 구독은 시작된 적이 없어 FREE 그대로다.
     */
    @Test
    fun `첫 구매가 확정 거절되면 회차를 닫고 카드를 지우며 새 등록으로 다시 구매하면 한 번에 된다`() {
        val team = scenario.team()
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        val setupId = scenario.completed(team)

        runBillingTickService()

        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val failed = onlyAttempt(root.id)
        assertThat(root.status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(requireNotNull(cycles.findById(failed.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(cycles.findOpenBySubscriptionId(requireNotNull(root.id))).isNull()
        assertThat(count("billing_entitlement_grants")).isZero()
        val card = requireNotNull(methods.findById(failed.paymentMethodId))
        assertThat(card.status).isEqualTo(MethodStatus.REVOKED)
        assertThat(card.keyDeletionRequestedAt).isNotNull()
        // 종료 알림은 갱신 거절로 끝날 때만이다(APP-1560)
        assertThat(count("notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID'")).isZero()
        val declined = getMyBillingSetupService(team.adminId, setupId)
        assertThat(declined.status).isEqualTo(SetupProgress.DECLINED)
        assertThat(declined.allowedActions).containsExactly(BillingAction.START_PURCHASE)
        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions)
            .contains(BillingAction.START_PURCHASE)
            .doesNotContain(BillingAction.RETRY_PAYMENT)

        scenario.completed(team)
        runBillingTickService()

        val active = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(active.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(count("billing_cycles")).isEqualTo(2)
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(active.id))).id)
            .isNotEqualTo(card.id)
    }

    @Test
    fun `집행 목록에서 빠진 공간도 이미 시작한 발급·승인은 끝까지 보내고 거절이면 회차를 닫는다`() {
        val team = scenario.team()
        // 목록이 통째로 비면 결제 기능이 꺼진 것이라 tick 이 쉰다. 다른 공간이 남아 있는 경우를 본다
        enforced.enforce(OTHER_WORKSPACE_ID)
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        scenario.completed(team)
        enforced.release(team.workspaceId)

        runBillingTickService()

        assertThat(pg.issueRequests.get()).isEqualTo(1)
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val failed = onlyAttempt(root.id)
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(requireNotNull(cycles.findById(failed.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
    }

    @Test
    fun `상위 트랜잭션 안에서 tick 을 부르면 claim 과 PG 호출을 시작하지 않고 거절한다`() {
        val team = scenario.team()
        val setupId = scenario.completed(team)

        assertThatThrownBy { transactionTemplate.execute { runBillingTickService() } }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(pg.issueRequests.get()).isZero()
        assertThat(requireNotNull(setups.findById(setupId)).claimGeneration).isZero()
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
