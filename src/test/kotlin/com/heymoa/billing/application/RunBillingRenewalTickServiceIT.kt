package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.LeaveWorkspaceService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 월 구독 갱신(APP-1559). 첫 구매를 실제 흐름으로 끝낸 뒤 기간 끝 시각으로 갱신 tick 을 부른다. */
class RunBillingRenewalTickServiceIT(
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val retryBillingPaymentService: RetryBillingPaymentService,
    private val methods: PaymentMethodRepository,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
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
    fun `기간이 끝난 구독은 다음 기간을 예정 기간으로 고정한 갱신 cycle 을 열고 늦게 승인돼도 기간을 밀지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val period = requireNotNull(root.currentPeriod)

        assertThat(runBillingRenewalTickService(period.end - Duration.ofSeconds(1))).isZero()
        assertThat(runBillingRenewalTickService(period.end)).isEqualTo(1)

        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        val expected = requireNotNull(root.anchor).periodAfter(period)
        assertThat(renewal.kind).isEqualTo(CycleKind.RENEWAL)
        assertThat(renewal.scheduledPeriod).isEqualTo(expected)
        assertThat(renewal.amountKrw).isEqualTo(9_900)
        assertThat(attempts.findAllByCycleId(requireNotNull(renewal.id)).single().status)
            .isEqualTo(AttemptStatus.PENDING)

        // 사흘 늦게 승인돼도 기간은 예정 기간 그대로다
        runBillingTickService(period.end + Duration.ofDays(3))

        val renewed = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(expected)
        assertThat(renewed.currentPaidCycleId).isEqualTo(renewal.id)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.PAID)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).period).isEqualTo(expected)
        val paid = grants.findEffective(requireNotNull(root.id), expected.start + Duration.ofDays(10))
            .single { it.sourceKind == GrantSourceKind.PAID }
        assertThat(paid.startsAt).isEqualTo(expected.start)
        assertThat(paid.endsAt).isEqualTo(expected.end)
        assertThat(pg.approvals).hasSize(2)
        // 같은 기간을 두 번 갱신하지 않는다
        assertThat(runBillingRenewalTickService(period.end + Duration.ofDays(4))).isZero()
        assertThat(count("billing_cycles")).isEqualTo(2)
    }

    @Test
    fun `두 갱신 작업자가 같은 root 잠금에 줄 서도 갱신 cycle·시도·승인·지급은 하나다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end

        val racing = transactionTemplate.execute {
            jdbcTemplate.queryForList("SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE", root.id)
            val first = CompletableFuture.supplyAsync { runBillingRenewalTickService(end) }
            val second = CompletableFuture.supplyAsync { runBillingRenewalTickService(end) }
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 2)
            first to second
        }
        val (first, second) = requireNotNull(racing)
        first.get(20, TimeUnit.SECONDS)
        second.get(20, TimeUnit.SECONDS)
        runBillingTickService(end + TICK)
        runBillingTickService(end + TICK)

        val renewals = jdbcTemplate.queryForList(
            "SELECT id FROM billing_cycles WHERE subscription_id = ? AND kind = 'RENEWAL'",
            String::class.java,
            root.id,
        )
        assertThat(renewals).hasSize(1)
        assertThat(attempts.findAllByCycleId(requireNotNull(renewals.single()))).hasSize(1)
        assertThat(pg.approvals).hasSize(2)
        assertThat(count("billing_entitlement_grants WHERE source_kind = 'PAID'")).isEqualTo(2)
    }

    /**
     * codex 4회차 3번. 갱신이 이미 열려 결과를 기다리는 구독(handler 가 무효과로 돌려주는 행) 10개가 후보 앞자리를 차지해도, 그 뒤에 기간이
     * 끝난 구독의 갱신을 연다. 후보 상한(`billing.claim-batch-size`)이 10 이다.
     */
    @Test
    fun `진전시킬 수 없는 구독 10개가 후보 앞에 있어도 뒤 구독의 갱신을 연다`() {
        val stalled = List(10) { purchased(scenario.team()) }
        val last = purchased(scenario.team())
        // 앞의 10개는 갱신 cycle·PENDING 시도를 열고 승인 tick 을 돌리지 않아 결과를 기다리는 채로 둔다
        assertThat(runBillingRenewalTickService(stalled.maxOf { requireNotNull(it.currentPeriod).end })).isEqualTo(10)

        runBillingRenewalTickService(requireNotNull(last.currentPeriod).end)

        assertThat(cycles.findOpenBySubscriptionId(requireNotNull(last.id))?.kind).isEqualTo(CycleKind.RENEWAL)
    }

    @Test
    fun `집행 목록에서 빠진 공간도 이미 시작한 구독은 기간이 끝나면 갱신을 연다`() {
        val team = scenario.team()
        enforced.enforce(OTHER_WORKSPACE_ID)
        val root = purchased(team)
        enforced.release(team.workspaceId)

        assertThat(runBillingRenewalTickService(requireNotNull(root.currentPeriod).end)).isEqualTo(1)

        assertThat(cycles.findOpenBySubscriptionId(requireNotNull(root.id))?.kind).isEqualTo(CycleKind.RENEWAL)
    }

    @Test
    fun `담당자가 나간 구독은 기간 끝에 청구 없이 끝난다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)

        runBillingRenewalTickService(requireNotNull(root.currentPeriod).end)
        runBillingTickService(requireNotNull(root.currentPeriod).end + TICK)

        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        assertThat(count("billing_cycles")).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `갱신을 연 뒤 결제자가 나가 청구 중단으로 닫히면 그 cycle 을 닫고 구독을 기간 끝으로 끝낸다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        assertThat(runBillingRenewalTickService(end)).isEqualTo(1)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        runBillingTickService(end + TICK)
        val halted = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        assertThat(halted.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(halted.errorCode).isEqualTo(ChargeAttemptHandler.CHARGE_HALTED)

        assertThat(runBillingRenewalTickService(end + TICK + TICK)).isEqualTo(1)

        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.ABANDONED)
        // 끝난 구독에 미납 유예 권한이 남지 않는다
        assertThat(grants.findEffective(requireNotNull(root.id), end + TICK + TICK)).isEmpty()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        // 다시 보지 않는다
        assertThat(runBillingRenewalTickService(end + Duration.ofDays(1))).isZero()
    }

    @Test
    fun `공간을 지운 뒤에는 갱신 청구를 만들지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        deleteWorkspaceService(team.adminId, team.workspaceId, team.name)

        runBillingRenewalTickService(requireNotNull(root.currentPeriod).end)
        runBillingTickService(requireNotNull(root.currentPeriod).end + TICK)

        assertThat(count("billing_cycles")).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
    }

    @Test
    fun `월말 기준일은 1월 31일에서 윤년 2월 29일, 3월 31일로 이어지고 짧은 달에 당긴 날짜가 굳지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val jan31 = kst("2028-01-31T10:00:00")
        val feb29 = kst("2028-02-29T10:00:00")
        val mar31 = kst("2028-03-31T10:00:00")
        forgePeriod(subscriptionId, BillingPeriod(kst("2027-12-31T10:00:00"), jan31))

        runBillingRenewalTickService(jan31)
        runBillingTickService(jan31 + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).currentPeriod)
            .isEqualTo(BillingPeriod(jan31, feb29))

        runBillingRenewalTickService(feb29)
        runBillingTickService(feb29 + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).currentPeriod)
            .isEqualTo(BillingPeriod(feb29, mar31))

        runBillingRenewalTickService(mar31)
        runBillingTickService(mar31 + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).currentPeriod)
            .isEqualTo(BillingPeriod(mar31, kst("2028-04-30T10:00:00")))
    }

    @Test
    fun `갱신 승인이 확정 거절되면 PAST_DUE 가 되고 자동 재청구 없이 유예 동안 권한을 유지하며 수동 재결제로 예정 기간을 되찾는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        val expected = root.nextPeriod()
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)

        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)

        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        val failed = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        // 자동 재청구는 없다
        runBillingRenewalTickService(end + Duration.ofDays(1))
        runBillingTickService(end + Duration.ofDays(1))
        recoverBillingTickService(end + Duration.ofDays(1))
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(attempts.findAllByCycleId(requireNotNull(renewal.id))).hasSize(1)
        // 유예 동안은 무제한 권한이 이어진다
        val during = grants.findEffective(subscriptionId, end + Duration.ofDays(6))
        assertThat(during.map { it.sourceKind }).contains(GrantSourceKind.GRACE)
        assertThat(during.single { it.sourceKind == GrantSourceKind.GRACE }.recordingAllowanceMs).isNull()

        retryBillingPaymentService(
            RetryBillingPaymentCommand(
                team.workspaceId,
                team.adminId,
                requireNotNull(renewal.id),
                "retry-${renewal.id}",
                requireNotNull(failed.id),
                pastDue.version,
                requireNotNull(methods.findActiveBySubscriptionId(subscriptionId)).methodVersion,
            ),
        )
        runBillingTickService(end + Duration.ofDays(2))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(expected)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.PAID)
    }

    @Test
    fun `미납 유예가 끝나면 갱신 cycle 은 ABANDONED, 구독은 ENDED 가 되고 권한은 Free 로 돌아간다`() {
        val team = scenario.team()
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        val renewalId = requireNotNull(requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId)).id)

        assertThat(runBillingRenewalTickService(end + GRACE - TICK)).isZero()
        assertThat(runBillingRenewalTickService(end + GRACE)).isEqualTo(1)

        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(requireNotNull(cycles.findById(renewalId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(grants.findEffective(subscriptionId, end + GRACE).map { it.sourceKind })
            .doesNotContain(GrantSourceKind.PAID, GrantSourceKind.GRACE)
    }

    /**
     * codex 4회차 8번. 유예 끝은 지금 설정값이 아니라 그 갱신 cycle 에 저장된 GRACE 지급의 끝이다. 설정을 바꿔 띄운 것과 같게, 저장된 지급의
     * 끝을 설정(7일)과 다르게 둔다 — 짧으면 그 시각에 닫고, 길면 설정 7일이 지나도 지급이 끝날 때까지 닫지 않는다.
     */
    @Test
    fun `미납 유예 종료는 설정값이 아니라 그 cycle 에 저장된 GRACE 지급의 끝으로 판단한다`() {
        val shorter = pastDue(scenario.team(), grace = Duration.ofDays(1))
        val longer = pastDue(scenario.team(), grace = Duration.ofDays(10))

        runBillingRenewalTickService(shorter.second + Duration.ofDays(1))
        assertThat(requireNotNull(subscriptions.findById(shorter.first)).status).isEqualTo(SubscriptionStatus.ENDED)

        runBillingRenewalTickService(longer.second + GRACE)
        assertThat(requireNotNull(subscriptions.findById(longer.first)).status).isEqualTo(SubscriptionStatus.PAST_DUE)
        runBillingRenewalTickService(longer.second + Duration.ofDays(10))
        assertThat(requireNotNull(subscriptions.findById(longer.first)).status).isEqualTo(SubscriptionStatus.ENDED)
    }

    /** 갱신 거절로 PAST_DUE 를 만들고 그 cycle 의 GRACE 지급 끝을 기간 끝 + [grace] 로 바꾼다. (root id, 기간 끝)을 돌려준다. */
    private fun pastDue(team: BillingScenario.Team, grace: Duration): Pair<String, Instant> {
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.PAST_DUE)
        jdbcTemplate.update(
            "UPDATE billing_entitlement_grants SET ends_at = ? WHERE subscription_id = ? AND source_kind = 'GRACE'",
            Timestamp.from(end + grace),
            subscriptionId,
        )
        return subscriptionId to end
    }

    @Test
    fun `결과 불명 갱신은 유예가 지나도 닫지 않고 복구 조회로 승인되면 예정 기간으로 이어진다`() {
        val team = scenario.team()
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.LOSE_RESPONSE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)

        runBillingRenewalTickService(end + GRACE + Duration.ofDays(1))
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        // 결과를 모르는 동안은 결과 대기 지급의 끝 시각이 지나도 Pro 다
        val waiting = grants.findEffective(subscriptionId, end + Duration.ofDays(40)).map { it.sourceKind }
        assertThat(waiting).contains(GrantSourceKind.GRACE)
        recoverBillingTickService(end + GRACE + Duration.ofDays(1))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(root.nextPeriod())
        assertThat(pg.approvals).hasSize(2)
    }

    private fun purchased(team: BillingScenario.Team): Subscription {
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        return root
    }

    /** 기준일 31일·10시(서울)와 그 기준의 지금 기간으로 바꾼다. 첫 승인 시각은 시험 시계라 원하는 날로 만들 수 없다. */
    private fun forgePeriod(subscriptionId: String, period: BillingPeriod) {
        jdbcTemplate.update(
            "UPDATE billing_subscriptions SET billing_anchor_day = 31, billing_anchor_local_time = '10:00:00', " +
                "current_period_start = ?, current_period_end = ? WHERE id = ?",
            Timestamp.from(period.start),
            Timestamp.from(period.end),
            subscriptionId,
        )
    }

    private fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(BillingAnchor.SEOUL).toInstant()

    private fun count(tableAndWhere: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $tableAndWhere", Int::class.java))

    private companion object {
        /** 갱신 tick 이 시도의 실행 예정 시각을 자기 시계로 찍으므로, 실행 tick 은 그보다 뒤 시각으로 돈다. */
        val TICK: Duration = Duration.ofSeconds(1)

        /** `billing.past-due-grace` 기본값(정책 미정, 잠정 7일). */
        val GRACE: Duration = Duration.ofDays(7)
    }
}
