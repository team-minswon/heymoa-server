package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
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
    private val retryBillingPaymentService: RetryBillingPaymentService,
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

    @Test
    fun `집행 목록에서 빠진 공간도 이미 시작한 발급·승인은 끝까지 보내고 새 재결제만 막힌다`() {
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
        // 목록 밖이라 조회에는 청구 상세가 없다. 버전 값과 무관하게 명령의 집행 검사가 먼저 막는다
        assertThatThrownBy {
            retryBillingPaymentService(
                RetryBillingPaymentCommand(
                    team.workspaceId,
                    team.adminId,
                    failed.cycleId,
                    "retry-1",
                    requireNotNull(failed.id),
                    0,
                    0,
                ),
            )
        }.isInstanceOf(BillingNotAvailableException::class.java)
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
