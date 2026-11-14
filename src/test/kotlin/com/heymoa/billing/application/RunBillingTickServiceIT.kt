package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingOperators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RunBillingTickServiceIT(
    private val runBillingTickService: RunBillingTickService,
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
    private val recoverBillingTickService: RecoverBillingTickService,
    private val requestOperatorRefund: RequestOperatorRefundService,
    private val operators: BillingOperators,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `카드를 여러 번 동시에 제출해도 발급·cycle·시도는 하나이고 tick 만으로 승인과 지급 하나가 된다`() {
        val team = scenario.team()
        val created = scenario.create(team)

        // 시작선만 맞추면 순차로 끝나도 통과한다. workspace 를 쥔 채 두 제출이 그 뒤에 줄 선 것을 확인하고 놓는다
        val pool = Executors.newFixedThreadPool(2)
        try {
            val waiting = transactionTemplate.execute {
                jdbcTemplate.queryForList("SELECT id FROM workspaces WHERE id = ? FOR UPDATE", team.workspaceId)
                val calls = List(2) { pool.submit<Any> { scenario.submit(team, created.setupId) } }
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
                calls
            }
            requireNotNull(waiting).forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        scenario.submit(team, created.setupId)
        assertThat(pg.issueRequests.get()).isEqualTo(1)
        assertThat(count("billing_cycles")).isEqualTo(1)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isZero()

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
        scenario.completed(team)

        assertThatThrownBy { transactionTemplate.execute { runBillingTickService() } }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(pg.chargeRequests.get()).isZero()
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
    }

    @Test
    fun `승인이 결과 불명이면 같은 묶음의 나머지는 보내지 않고 전송 기록 없는 PENDING 으로 되돌린다`() {
        val teams = List(3) { scenario.team() }
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        teams.forEach { scenario.completed(it) }

        val processed = runBillingTickService(Instant.now())

        val all = teams.map(::attemptOf)
        assertThat(processed).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(all.map { it.status })
            .containsExactlyInAnyOrder(AttemptStatus.UNKNOWN, AttemptStatus.PENDING, AttemptStatus.PENDING)
        val deferred = all.filter { it.status == AttemptStatus.PENDING }
        assertThat(deferred).allSatisfy {
            assertThat(it.firstDispatchedAt).isNull()
            assertThat(it.leaseUntil).isNull()
            assertThat(it.claimGeneration).isEqualTo(1)
        }
    }

    @Test
    fun `승인 전송 보류 중 실행 tick 은 승인을 집지 않고 같은 tick 의 환불은 보낸다`() {
        val paid = scenario.team()
        scenario.completed(paid)
        val start = Instant.now()
        runBillingTickService(start)
        val unknown = scenario.team()
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(unknown)
        runBillingTickService(start + Duration.ofSeconds(1))
        val waiting = scenario.team()
        scenario.completed(waiting)
        operators.allow(paid.adminId)
        requestOperatorRefund(
            RequestOperatorRefundCommand(paid.adminId, requireNotNull(attemptOf(paid).id), "문의 환불", "refund-1"),
        )

        runBillingTickService(start + Duration.ofSeconds(30))

        val untouched = attemptOf(waiting)
        assertThat(untouched.status).isEqualTo(AttemptStatus.PENDING)
        assertThat(untouched.claimGeneration).isZero()
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(pg.sentCancels).hasSize(1)
    }

    @Test
    fun `보류 시간이 지나면 한 건을 보내고 확정 결과면 보류가 풀려 나머지도 나간다`() {
        val teams = List(3) { scenario.team() }
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        teams.forEach { scenario.completed(it) }
        val start = Instant.now()
        runBillingTickService(start)

        runBillingTickService(start + Duration.ofSeconds(30))
        assertThat(pg.chargeRequests.get()).isEqualTo(1)

        runBillingTickService(start + Duration.ofSeconds(90))

        assertThat(pg.chargeRequests.get()).isEqualTo(3)
        assertThat(teams.map { attemptOf(it).status })
            .containsExactlyInAnyOrder(AttemptStatus.UNKNOWN, AttemptStatus.SUCCEEDED, AttemptStatus.SUCCEEDED)
    }

    @Test
    fun `보류 뒤 보낸 한 건이 또 결과 불명이면 보류가 1분에서 2분으로 길어진다`() {
        val teams = List(3) { scenario.team() }
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT, Charge.UNKNOWN_NO_EFFECT)
        teams.forEach { scenario.completed(it) }
        val start = Instant.now()
        runBillingTickService(start)
        runBillingTickService(start + Duration.ofSeconds(90))
        assertThat(pg.chargeRequests.get()).isEqualTo(2)

        // 1분 보류였다면 풀렸을 시각이다
        runBillingTickService(start + Duration.ofSeconds(180))

        val waiting = teams.map(::attemptOf).single { it.status == AttemptStatus.PENDING }
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(waiting.claimGeneration).isEqualTo(2)

        runBillingTickService(start + Duration.ofSeconds(240))

        assertThat(pg.chargeRequests.get()).isEqualTo(3)
        assertThat(teams.map { attemptOf(it).status }).doesNotContain(AttemptStatus.PENDING)
    }

    @Test
    fun `승인 전송 보류 중에도 결과 불명 시도의 조회 복구는 돌고 조회 결과는 보류를 풀지 않는다`() {
        val teams = List(3) { scenario.team() }
        pg.nextCharge(Charge.LOSE_RESPONSE, Charge.UNKNOWN_NO_EFFECT)
        teams.forEach { scenario.completed(it) }
        val start = Instant.now()
        runBillingTickService(start)
        // 둘째 결과 불명으로 보류가 2분(start + 90초 + 2분까지)이 된다
        runBillingTickService(start + Duration.ofSeconds(90))

        recoverBillingTickService(start + Duration.ofSeconds(120))

        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(teams.map { attemptOf(it).status })
            .containsExactlyInAnyOrder(AttemptStatus.SUCCEEDED, AttemptStatus.UNKNOWN, AttemptStatus.PENDING)

        runBillingTickService(start + Duration.ofSeconds(150))

        val waiting = teams.map(::attemptOf).single { it.status == AttemptStatus.PENDING }
        assertThat(waiting.claimGeneration).isEqualTo(2)
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
    }

    private fun attemptOf(team: BillingScenario.Team) =
        onlyAttempt(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).id)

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
