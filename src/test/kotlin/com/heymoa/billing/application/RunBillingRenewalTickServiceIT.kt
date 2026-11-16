package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.EnforcedBillingWorkspaces.Companion.OTHER_WORKSPACE_ID
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.fixture.BillingFixtures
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
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val resumeBillingSubscriptionService: ResumeBillingSubscriptionService,
    private val recoverBillingTickService: RecoverBillingTickService,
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
    private val properties: BillingProperties,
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
        assertThat(renewal.amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)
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

    /**
     * 갱신 금액은 지금 설정이 아니라 직전에 결제한 회차의 스냅샷(동의한 조건)에서 온다. 설정을 바꾼 것과 같은 상황을 만들려고 직전 회차의
     * 금액만 다른 값으로 둔다(설정은 시험 중에 바꿀 수 없다). PG 가 받은 승인 요청의 금액으로 본다. 요금제 조회의 다음 결제 금액도 그 금액이다.
     */
    @Test
    fun `갱신은 금액 설정이 아니라 직전에 결제한 회차의 금액으로 청구하고 요금제 조회의 다음 결제 금액도 그 금액이다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        jdbcTemplate.update(
            "UPDATE billing_cycles SET amount_krw = 5000, " +
                "plan_snapshot = jsonb_set(plan_snapshot, '{amountKrw}', '5000') WHERE id = ?",
            root.currentPaidCycleId,
        )
        val shown = getWorkspaceBillingService(team.workspaceId, team.adminId)
        assertThat(shown.product?.amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)
        assertThat(shown.detail?.nextChargeAmountKrw).isEqualTo(5_000)

        runBillingRenewalTickService(end)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        assertThat(renewal.amountKrw).isEqualTo(5_000)
        runBillingTickService(end + TICK)

        assertThat(pg.sentCharges.last().amountKrw).isEqualTo(shown.detail?.nextChargeAmountKrw)
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).currentPaidCycleId)
            .isEqualTo(renewal.id)
    }

    @Test
    fun `해지를 예약하면 요금제 조회의 다음 결제 금액이 없다`() {
        val team = scenario.team()
        val root = purchased(team)
        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).detail?.nextChargeAmountKrw)
            .isEqualTo(BillingFixtures.PLAN.amountKrw)

        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-next", root.version),
        )

        val billing = getWorkspaceBillingService(team.workspaceId, team.adminId)
        assertThat(billing.detail).isNotNull()
        assertThat(billing.detail?.nextChargeAmountKrw).isNull()
    }

    /** 가격을 바꾸는 길은 상품 버전을 올리는 것이다. 동의한 버전이 지금 상품 버전과 다르면 갱신을 열지 않고 기간 끝에 끝난다(새로 동의해 산다). */
    @Test
    fun `동의한 상품 버전이 지금 상품 버전과 다르면 갱신을 열지 않고 기간 끝에 끝난다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        jdbcTemplate.update("UPDATE billing_subscriptions SET policy_version = 'OLD_V0' WHERE id = ?", root.id)
        val charges = pg.chargeRequests.get()

        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)

        assertThat(cycles.findOpenBySubscriptionId(requireNotNull(root.id))).isNull()
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        assertThat(pg.chargeRequests.get()).isEqualTo(charges)
    }

    /**
     * V07 3절 1번. 갱신은 끝난 기간 바로 다음 기간으로 열리므로, 기간 끝에서 `billing.renewal-overdue-after` 넘게 지나 열면 그동안 Free 로
     * 지낸 지나간 기간을 청구한다. 그렇게 늦었으면 회차를 열지 않고 청구 없이 끝낸다.
     */
    @Test
    fun `기간 끝에서 갱신 기한이 넘게 지난 구독은 회차를 열지 않고 청구 없이 끝난다`() {
        val team = scenario.team()
        val root = purchased(team)
        val late = requireNotNull(root.currentPeriod).end + properties.renewalOverdueAfter + Duration.ofSeconds(1)
        val charges = pg.chargeRequests.get()

        assertThat(runBillingRenewalTickService(late)).isEqualTo(1)
        runBillingTickService(late + TICK)

        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(charges)
    }

    @Test
    fun `기한 안에 늦게 열린 갱신은 기간을 밀지 않고 다음 기간으로 연다`() {
        val team = scenario.team()
        val root = purchased(team)
        val period = requireNotNull(root.currentPeriod)

        assertThat(runBillingRenewalTickService(period.end + Duration.ofHours(23))).isEqualTo(1)

        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        assertThat(renewal.scheduledPeriod).isEqualTo(root.nextPeriod())
        assertThat(
            attempts.findAllByCycleId(requireNotNull(renewal.id)).single().status,
        ).isEqualTo(AttemptStatus.PENDING)
    }

    /**
     * V07 3절 1번의 시나리오. 지난 결제의 수동 확인(미정산)이 남아 갱신이 건너뛰어지던 구독은, 기한이 지나면 그 확인이 남아 있든 운영자가
     * 닫았든 청구 없이 끝난다. 한 달 넘게 밀렸다가 풀려도 지나간 달들의 승인이 잇달아 나가지 않는다.
     */
    @Test
    fun `미정산으로 건너뛰던 갱신은 기한이 지나면 미정산이 남든 풀리든 청구 없이 끝나고 밀린 달을 잇달아 청구하지 않는다`() {
        val waiting = purchased(scenario.team())
        val released = purchased(scenario.team())
        val end = listOf(waiting, released).maxOf { requireNotNull(it.currentPeriod).end }
        listOf(waiting, released).forEach {
            jdbcTemplate.update(
                "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id IN " +
                    "(SELECT id FROM billing_payment_attempts WHERE subscription_id = ?)",
                it.id,
            )
        }
        val charges = pg.chargeRequests.get()
        // 기한 안에서는 미정산이라 건너뛴다
        runBillingRenewalTickService(end)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(waiting.id))).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)

        // 한 달 넘게 지나 한 구독의 확인을 운영자가 닫았다
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET requires_manual_review = false WHERE subscription_id = ?",
            released.id,
        )
        val later = end + Duration.ofDays(40)
        repeat(3) { i ->
            val at = later + TICK.multipliedBy(2L * i)
            runBillingRenewalTickService(at)
            runBillingTickService(at + TICK)
        }

        assertThat(pg.chargeRequests.get()).isEqualTo(charges)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
        listOf(waiting, released).forEach {
            val ended = requireNotNull(subscriptions.findById(requireNotNull(it.id)))
            assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
            assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        }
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

    /** 목록을 통째로 비워도 결제 행이 있으면 worker 가 돈다 — 목록은 새 구매를 시작할 수 있는가만 가른다. */
    @Test
    fun `집행 목록을 통째로 비워도 이미 시작한 구독은 기간이 끝나면 갱신을 연다`() {
        val team = scenario.team()
        val root = purchased(team)
        val saved = enforced.ids.toSet()
        enforced.ids.clear()
        try {
            assertThat(runBillingRenewalTickService(requireNotNull(root.currentPeriod).end)).isEqualTo(1)
        } finally {
            enforced.ids += saved
        }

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
        // 끝난 구독에 결과 대기 권한이 남지 않는다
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

    /**
     * APP-1623. 갱신 승인이 확정 거절되면 그 결과 TX 에서 구독을 미납 유예(PAST_DUE)로 두고 끝 시각을 거절 확정 시각 + 3일로 남긴다. 갱신 cycle 은
     * 열린 채라 결과 대기 지급이 Pro 를 잇고, 거절된 카드는 지운다. ADMIN 마다 알림과 메일 의도가 하나씩이고 자동 재청구는 없다.
     */
    @Test
    fun `갱신 승인이 확정 거절되면 미납 유예로 두고 Pro 를 이으며 ADMIN 마다 알림과 메일을 남긴다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        // 요금제 조회는 벽시계로 본다
        val end = endedInPast(root)
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)

        runBillingRenewalTickService(end)
        val renewalId = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId)?.id)
        runBillingTickService(end + TICK)

        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        // 실행 tick 의 시계는 벽시계를 옮긴 것이라 몇 ms 늦다
        assertThat(pastDue.pastDueEndsAt).isBetween(
            end + TICK + properties.pastDueGrace,
            end + Duration.ofDays(3).plusMinutes(1),
        )
        assertThat(properties.pastDueGrace).isEqualTo(Duration.ofDays(3))
        assertThat(requireNotNull(cycles.findById(renewalId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(attempts.findAllByCycleId(renewalId).single().status).isEqualTo(AttemptStatus.FAILED)
        // 유예 끝 직전까지 Pro 다
        assertThat(grants.findEffective(subscriptionId, end + Duration.ofDays(2)).map { it.sourceKind })
            .contains(GrantSourceKind.RENEWAL_PENDING)
        val card = jdbcTemplate.queryForMap(
            "SELECT status, key_deletion_requested_at FROM billing_payment_methods WHERE subscription_id = ?",
            subscriptionId,
        )
        assertThat(card["status"]).isEqualTo("REVOKED")
        assertThat(card["key_deletion_requested_at"]).isNotNull()
        assertDeclinedNotified(team, renewalId)
        assertThat(count("notifications WHERE type = '$ENDED_UNPAID'")).isZero()
        val billing = getWorkspaceBillingService(team.workspaceId, team.adminId)
        assertThat(billing.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(billing.pastDueEndsAt).isEqualTo(pastDue.pastDueEndsAt)
        assertThat(billing.entitlement?.kind).isEqualTo(GrantSourceKind.RENEWAL_PENDING)
        assertThat(billing.allowedActions)
            .containsExactlyInAnyOrder(BillingAction.CHANGE_CARD, BillingAction.CANCEL_SUBSCRIPTION)
        assertThat(getWorkspaceBillingService(team.workspaceId, team.memberId).allowedActions).isEmpty()
        // 자동 재청구는 없다
        runBillingRenewalTickService(end + Duration.ofDays(1))
        runBillingTickService(end + Duration.ofDays(1))
        recoverBillingTickService(end + Duration.ofDays(1))
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(count("billing_cycles")).isEqualTo(2)
    }

    /** 미납 유예 중 다른 ADMIN 이 카드를 등록하면 발급 결과 TX 가 열린 갱신에 새 시도를 만들어 바로 청구한다. 승인되면 원래 예정 기간으로 ACTIVE 다. */
    @Test
    fun `미납 중 새 카드를 등록하면 바로 다시 청구해 승인되면 원래 예정 기간으로 ACTIVE 가 된다`() {
        val team = scenario.team(admins = 2)
        val pastDue = pastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val newPayer = team.adminIds.last()

        val setupId = scenario.create(team, newPayer, purpose = SetupPurpose.REPLACE).setupId
        scenario.submit(team, setupId, newPayer)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.PENDING)
        runBillingTickService()

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.pastDueEndsAt).isNull()
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(renewed.currentPaidCycleId).isEqualTo(pastDue.renewalId)
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.PAID)
        assertThat(requireNotNull(methods.findActiveBySubscriptionId(subscriptionId)).payerUserId).isEqualTo(newPayer)
        assertThat(pg.approvals).hasSize(2)
        // 첫 조회가 이미 완료여도 결제했다는 사실이 실린다(APP-1625)
        val completed = scenario.status(team, setupId, newPayer)
        assertThat(completed.status).isEqualTo(SetupProgress.COMPLETED)
        assertThat(completed.originAttempt?.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(completed.originAttempt?.cycleId).isEqualTo(pastDue.renewalId)
        assertThat(completed.paidPeriod).isEqualTo(pastDue.root.nextPeriod())
    }

    /** 평소 카드 교체는 다음 갱신(등록 뒤에 열린 cycle)에 쓰여도 그 등록이 청구한 것이 아니다. 교체 결과 화면에 결제가 실리지 않는다(APP-1625). */
    @Test
    fun `평소 카드 교체 뒤 다음 갱신이 그 카드로 승인돼도 교체 등록의 상태에는 결제가 실리지 않는다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val newPayer = team.adminIds.last()
        val setupId = scenario.create(team, newPayer, purpose = SetupPurpose.REPLACE).setupId
        scenario.submit(team, setupId, newPayer)

        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)

        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).currentPaidCycleId)
            .isNotEqualTo(root.currentPaidCycleId)
        assertThat(pg.approvals).hasSize(2)
        val view = scenario.status(team, setupId, newPayer)
        assertThat(view.status).isEqualTo(SetupProgress.COMPLETED)
        assertThat(view.originAttempt).isNull()
        assertThat(view.paidPeriod).isNull()
    }

    /** 새 카드도 확정 거절되면 그 카드만 지우고 구독은 PAST_DUE·끝 시각 그대로다. 알림·메일은 다시 내지 않는다. */
    @Test
    fun `미납 중 등록한 새 카드도 거절되면 그 카드만 지우고 미납 유예와 끝 시각은 그대로다`() {
        val team = scenario.team(admins = 2)
        val pastDue = pastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)

        val setupId = scenario.create(team, purpose = SetupPurpose.REPLACE).setupId
        scenario.submit(team, setupId)
        runBillingTickService()

        val still = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(still.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(still.pastDueEndsAt).isEqualTo(pastDue.root.pastDueEndsAt)
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.FAILED)
        assertThat(methods.findActiveBySubscriptionId(subscriptionId)).isNull()
        assertThat(count("billing_payment_methods WHERE status = 'REVOKED' AND key_deletion_requested_at IS NOT NULL"))
            .isEqualTo(2)
        assertDeclinedNotified(team, pastDue.renewalId)
        assertThat(scenario.status(team, setupId).allowedActions).containsExactly(BillingAction.CHANGE_CARD)
        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions)
            .contains(BillingAction.CHANGE_CARD)
    }

    /** 유예가 끝나면 갱신 tick 이 cycle ABANDONED·결과 대기 지급 회수·ENDED/UNPAID 로 닫고 ADMIN 마다 종료 알림을 남긴다. */
    @Test
    fun `미납 유예가 끝나면 갱신 tick 이 구독을 미납 종료하고 종료 알림을 남긴다`() {
        val team = scenario.team(admins = 2)
        val pastDue = pastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val endsAt = requireNotNull(pastDue.root.pastDueEndsAt)

        assertThat(runBillingRenewalTickService(endsAt - TICK)).isZero()
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(runBillingRenewalTickService(endsAt)).isEqualTo(1)

        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(ended.pastDueEndsAt).isNull()
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(
            grants.findBySource(
                subscriptionId,
                GrantSourceKind.RENEWAL_PENDING,
                EntitlementGrant.renewalPendingSourceKey(pastDue.renewalId),
            )?.status,
        ).isEqualTo(GrantStatus.REVOKED)
        assertThat(grants.findEffective(subscriptionId, endsAt).map { it.sourceKind })
            .doesNotContain(GrantSourceKind.PAID, GrantSourceKind.RENEWAL_PENDING)
        assertEndedUnpaidNotified(team, pastDue.renewalId)
        assertThat(runBillingRenewalTickService(endsAt + Duration.ofDays(1))).isZero()
    }

    /** 유예 끝에 새 카드의 재청구 결과를 모르면 닫지 않고 조회 복구를 기다린다. 승인으로 확정되면 ACTIVE 로 이어진다. */
    @Test
    fun `미납 유예가 끝나도 결과를 모르는 재청구가 있으면 닫지 않고 승인되면 이어진다`() {
        val team = scenario.team()
        val pastDue = pastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val endsAt = requireNotNull(pastDue.root.pastDueEndsAt)
        pg.nextCharge(ScriptedBillingProvider.Charge.LOSE_RESPONSE)
        val setupId = scenario.create(team, purpose = SetupPurpose.REPLACE).setupId
        scenario.submit(team, setupId)
        runBillingTickService()
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).last().status).isEqualTo(AttemptStatus.UNKNOWN)

        assertThat(runBillingRenewalTickService(endsAt + Duration.ofDays(1))).isZero()
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(grants.findEffective(subscriptionId, endsAt + Duration.ofDays(1)).map { it.sourceKind })
            .contains(GrantSourceKind.RENEWAL_PENDING)

        recoverBillingTickService(endsAt + Duration.ofDays(1))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(count("notifications WHERE type = '$ENDED_UNPAID'")).isZero()
    }

    /** 미납 유예 중 해지는 예약이 아니라 그 자리 종료다(ENDED/EXPIRED). 재개는 받지 않는다. */
    @Test
    fun `미납 유예 중 해지하면 그 자리에서 열린 갱신을 닫고 구독을 끝낸다`() {
        val team = scenario.team()
        val pastDue = pastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val version = pastDue.root.version
        val change = { key: String -> ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, key, version) }
        assertThat(runCatching { resumeBillingSubscriptionService(change("resume")) }.exceptionOrNull())
            .isInstanceOf(BillingStateChangedException::class.java)

        val canceled = cancelBillingSubscriptionService(change("cancel"))

        assertThat(canceled.status).isEqualTo(SubscriptionStatus.ENDED)
        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(grants.findEffective(subscriptionId, pastDue.end + Duration.ofDays(1)).map { it.sourceKind })
            .doesNotContain(GrantSourceKind.RENEWAL_PENDING)
        // 같은 키 재전송은 지금 상태를 돌려준다
        assertThat(cancelBillingSubscriptionService(change("cancel")).status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(count("notifications WHERE type = '$ENDED_UNPAID'")).isZero()
    }

    /** 미납 유예 중 결과를 모르는 재청구가 있으면 해지를 받지 않는다(늦은 승인이 닫힌 cycle 로 보상 환불되지 않게). */
    @Test
    fun `미납 유예 중 재청구 결과를 모르면 해지를 진행 중으로 거절한다`() {
        val team = scenario.team()
        val pastDue = pastDue(team)
        pg.nextCharge(ScriptedBillingProvider.Charge.UNKNOWN_NO_EFFECT)
        val setupId = scenario.create(team, purpose = SetupPurpose.REPLACE).setupId
        scenario.submit(team, setupId)
        runBillingTickService()
        val version = requireNotNull(subscriptions.findById(requireNotNull(pastDue.root.id))).version

        val result = runCatching {
            cancelBillingSubscriptionService(
                ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel", version),
            )
        }

        assertThat(result.exceptionOrNull()).isInstanceOf(BillingInProgressException::class.java)
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(pastDue.root.id))).status)
            .isEqualTo(SubscriptionStatus.PAST_DUE)
    }

    @Test
    fun `결과 불명 갱신은 유예가 지나도 닫지 않고 복구 조회로 승인되면 예정 기간으로 이어진다`() {
        val team = scenario.team()
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.LOSE_RESPONSE)
        // PG 도 같은 날 승인한다 — 조회는 전송 날짜로 찾는다
        pg.clock = shiftedTo(end + TICK)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)

        runBillingRenewalTickService(end + OLD_PAST_DUE_GRACE + Duration.ofDays(1))
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        // 결과를 모르는 동안은 결과 대기 지급의 끝 시각이 지나도 Pro 다
        val waiting = grants.findEffective(subscriptionId, end + Duration.ofDays(40)).map { it.sourceKind }
        assertThat(waiting).contains(GrantSourceKind.RENEWAL_PENDING)
        recoverBillingTickService(end + OLD_PAST_DUE_GRACE + Duration.ofDays(1))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(root.nextPeriod())
        assertThat(pg.approvals).hasSize(2)
    }

    @Test
    fun `결과 불명 갱신을 조회가 거절로 확정하면 그때 미납 유예가 시작되고 유예 끝에 미납 종료한다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.UNKNOWN_THEN_DECLINED)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        assertThat(
            attempts.findAllByCycleId(requireNotNull(renewal.id)).single().status,
        ).isEqualTo(AttemptStatus.UNKNOWN)
        // 모르는 동안은 갱신 tick 이 닫지 않고 Pro 다
        val later = end + Duration.ofDays(5)
        runBillingRenewalTickService(later)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(grants.findEffective(subscriptionId, later).map { it.sourceKind })
            .contains(GrantSourceKind.RENEWAL_PENDING)

        recoverBillingTickService(later)

        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(pastDue.pastDueEndsAt).isBetween(
            later + properties.pastDueGrace,
            later + properties.pastDueGrace + TICK,
        )
        assertDeclinedNotified(team, requireNotNull(renewal.id))

        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))

        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(grants.findEffective(subscriptionId, requireNotNull(pastDue.pastDueEndsAt))).isEmpty()
        assertThat(pg.approvals).hasSize(1)
        assertEndedUnpaidNotified(team, requireNotNull(renewal.id))
    }

    /**
     * 미납 알림은 거절 반영과 같은 TX 에 묶인다(APP-1623). 알림 넣기를 실패시키면(알림 표에 던지는 트리거) 거절 반영 전체가 롤백돼 시도·회차·구독·
     * 결과 대기 지급·카드가 그대로이고, 트리거를 거둔 뒤 복구 tick 이 조회로 거절을 다시 반영할 때 미납 유예와 알림이 함께 생긴다.
     * 리스너를 커밋 뒤 실행으로 바꾸면 첫 반영이 커밋돼 이 시험이 실패한다.
     */
    @Test
    fun `미납 알림 넣기가 실패하면 갱신 거절 반영이 통째로 되돌아가고 복구 tick 에서 미납과 알림이 함께 생긴다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        val renewalId = requireNotNull(renewal.id)

        failNotificationInserts {
            runBillingTickService(end + TICK)
        }

        val attempt = attempts.findAllByCycleId(renewalId).single()
        assertThat(attempt.status).isNotEqualTo(AttemptStatus.FAILED)
        assertThat(requireNotNull(cycles.findById(renewalId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(
            grants.findBySource(
                subscriptionId,
                GrantSourceKind.RENEWAL_PENDING,
                EntitlementGrant.renewalPendingSourceKey(renewalId),
            )?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(count("billing_payment_methods WHERE key_deletion_requested_at IS NOT NULL")).isZero()
        assertThat(count("notifications WHERE type = '$PAYMENT_DECLINED'")).isZero()
        assertThat(count("outbox_events WHERE event_type = 'PAYMENT_DECLINED_MAIL_REQUESTED'")).isZero()

        // 리스가 지난 시도를 복구 tick 이 집어 조회로 거절을 확정한다
        recoverBillingTickService(end + Duration.ofDays(1))

        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(attempts.findAllByCycleId(renewalId).single().status).isEqualTo(AttemptStatus.FAILED)
        assertDeclinedNotified(team, renewalId)
    }

    private fun assertEndedUnpaidNotified(team: BillingScenario.Team, cycleId: String) =
        assertAdminsNotified(team, cycleId, ENDED_UNPAID)

    /** 미납 알림은 ADMIN 마다 한 건이고 메일 의도(갱신 cycle id, 받는 사람)도 ADMIN 마다 한 행이다. */
    private fun assertDeclinedNotified(team: BillingScenario.Team, cycleId: String) {
        assertAdminsNotified(team, cycleId, PAYMENT_DECLINED)
        val mails = jdbcTemplate.queryForList(
            "SELECT aggregate_id, payload->>'recipientUserId' AS recipient FROM outbox_events WHERE event_type = ?",
            "PAYMENT_DECLINED_MAIL_REQUESTED",
        )
        assertThat(mails.map { it["recipient"] }).containsExactlyInAnyOrderElementsOf(team.adminIds)
        assertThat(mails).allSatisfy { assertThat(it["aggregate_id"]).isEqualTo(cycleId) }
    }

    /** 그 공간의 ADMIN 마다 그 회차를 가리키는 [type] 알림 한 건이고 MEMBER 에게는 없다. payload 는 공간 id·이름이다. */
    private fun assertAdminsNotified(team: BillingScenario.Team, cycleId: String, type: String) {
        val rows = jdbcTemplate.queryForList(
            "SELECT user_id, resource_id, payload->>'workspaceId' AS ws, payload->>'workspaceName' AS name " +
                "FROM notifications WHERE type = ?",
            type,
        )
        assertThat(rows.map { it["user_id"] }).containsExactlyInAnyOrderElementsOf(team.adminIds)
        assertThat(rows).allSatisfy {
            assertThat(it["resource_id"]).isEqualTo(cycleId)
            assertThat(it["ws"]).isEqualTo(team.workspaceId)
            assertThat(it["name"]).isEqualTo(team.name)
        }
    }

    /** 알림 표 INSERT 를 실패시키는 트리거를 [block] 동안만 건다. 빈이나 컨텍스트를 바꾸지 않는다. */
    private fun failNotificationInserts(block: () -> Unit) {
        jdbcTemplate.execute(
            "CREATE OR REPLACE FUNCTION test_fail_notification_insert() RETURNS trigger AS \$\$ " +
                "BEGIN RAISE EXCEPTION 'test: notification insert blocked'; END \$\$ LANGUAGE plpgsql",
        )
        jdbcTemplate.execute(
            "CREATE TRIGGER test_fail_notification_insert BEFORE INSERT ON notifications " +
                "FOR EACH ROW EXECUTE FUNCTION test_fail_notification_insert()",
        )
        try {
            block()
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS test_fail_notification_insert ON notifications")
            jdbcTemplate.execute("DROP FUNCTION IF EXISTS test_fail_notification_insert()")
        }
    }

    /**
     * 거절 반영(결과 TX)이 root 잠금에서 해지·재개·카드 교체와 겹쳐도 상태가 모순되지 않는다. root 를 쥔 채 넷을 줄 세우고(`awaitLockWaiters`)
     * 풀면, 어느 순서로 들어가도 구독은 미납 유예 하나이고 재개는 거절된다. 해지는 거절보다 먼저면 예약, 뒤면 버전이 바뀌어 거절이다. 카드 교체는
     * 거절보다 먼저면 진행 중, 뒤면 미납 중 등록으로 열린다. 명령은 벽시계로 보므로 기간을 지난 시각으로 옮긴다.
     */
    @Test
    fun `갱신 거절 반영이 해지·재개·카드 교체와 겹쳐도 구독은 미납 유예 하나이고 명령은 상태에 맞게 갈린다`() {
        val team = scenario.team()
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = endedInPast(root)
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        val version = requireNotNull(subscriptions.findById(subscriptionId)).version
        val change = { key: String -> ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, key, version) }

        val racing = transactionTemplate.execute {
            jdbcTemplate.queryForList("SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE", subscriptionId)
            val tasks = listOf(
                CompletableFuture.supplyAsync { runCatching { runBillingTickService(end + TICK) } },
                CompletableFuture.supplyAsync { runCatching { cancelBillingSubscriptionService(change("cancel")) } },
                CompletableFuture.supplyAsync { runCatching { resumeBillingSubscriptionService(change("resume")) } },
                CompletableFuture.supplyAsync {
                    runCatching { scenario.create(team, purpose = SetupPurpose.REPLACE) }
                },
            )
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = 4)
            tasks
        }
        val (tick, cancel, resume, replace) = requireNotNull(racing).map { it.get(20, TimeUnit.SECONDS) }

        assertThat(tick.isSuccess).isTrue()
        // 해지 예약은 갱신 결과를 기다리는 동안이면 받고, 미납이 된 뒤면 화면이 본 버전이 낡아 받지 않는다. 재개는 둘 다 받지 않는다
        if (cancel.isFailure) {
            assertThat(
                cancel.exceptionOrNull(),
            ).isInstanceOf(BillingStateChangedException::class.java)
        }
        assertThat(resume.exceptionOrNull()).isInstanceOf(BillingStateChangedException::class.java)
        // 카드 교체는 거절 반영보다 먼저면 미정산 갱신 시도로 진행 중, 뒤면 미납 중 등록이라 열린다
        if (replace.isFailure) {
            assertThat(replace.exceptionOrNull()).isInstanceOf(BillingInProgressException::class.java)
        }
        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(pastDue.cancelAtPeriodEnd).isEqualTo(cancel.isSuccess)
        assertThat(cycles.findOpenBySubscriptionId(subscriptionId)).isNotNull()
        assertThat(count("billing_payment_methods WHERE status = 'ACTIVE'")).isZero()
        assertThat(count("billing_setups WHERE purpose = 'REPLACE'")).isEqualTo(if (replace.isSuccess) 1 else 0)
    }

    /**
     * 갱신 결과를 기다리는 동안에도 해지 예약을 받는다 — 뜻은 「지금 확인 중인 결제의 다음부터 청구하지 않는다」다. 대기 중인 갱신이 승인으로
     * 확정되면 그 기간은 지급되고, 기간 끝에 청구 없이 EXPIRED 로 닫힌다.
     */
    @Test
    fun `갱신 결과를 기다리는 동안 해지를 예약하면 승인된 기간은 지급되고 그 기간 끝에 청구 없이 끝난다`() {
        val team = scenario.team()
        val waiting = waitingRenewal(team, ScriptedBillingProvider.Charge.LOSE_RESPONSE)
        val subscriptionId = requireNotNull(waiting.root.id)
        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions)
            .contains(BillingAction.CANCEL_SUBSCRIPTION)

        val canceled = cancelBillingSubscriptionService(waiting.cancel)

        assertThat(canceled.cancelAtPeriodEnd).isTrue()
        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions)
            .doesNotContain(BillingAction.CANCEL_SUBSCRIPTION)
        recoverBillingTickService(waiting.end + Duration.ofMinutes(5))
        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.cancelAtPeriodEnd).isTrue()
        assertThat(renewed.currentPeriod).isEqualTo(waiting.root.nextPeriod())
        val next = requireNotNull(renewed.currentPeriod)
        assertThat(grants.findEffective(subscriptionId, next.start + Duration.ofDays(1)).map { it.sourceKind })
            .contains(GrantSourceKind.PAID)
        val charged = pg.chargeRequests.get()

        runBillingRenewalTickService(next.end)
        runBillingTickService(next.end + TICK)

        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        assertThat(pg.chargeRequests.get()).isEqualTo(charged)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isEqualTo(1)
        assertThat(pg.approvals).hasSize(2)
    }

    @Test
    fun `갱신은 조회가 90초 뒤에도 못 찾음이어도 망취소하지 않고 결과 대기로 남는다`() {
        val team = scenario.team()
        val waiting = waitingRenewal(team, ScriptedBillingProvider.Charge.UNKNOWN_NO_EFFECT)
        val subscriptionId = requireNotNull(waiting.root.id)

        listOf(2L, 5L, 30L).forEach { recoverBillingTickService(waiting.end + Duration.ofMinutes(it)) }

        assertThat(pg.findRequests.get()).isEqualTo(3)
        assertThat(pg.netCancelRequests.get()).isZero()
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        assertThat(attempts.findAllByCycleId(requireNotNull(renewal.id)).single().status)
            .isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
    }

    @Test
    fun `갱신 결과를 기다리는 동안 해지를 예약해도 거절로 확정되면 미납 유예이고 유예 끝에 미납 종료다`() {
        val team = scenario.team()
        val waiting = waitingRenewal(team, ScriptedBillingProvider.Charge.UNKNOWN_THEN_DECLINED)
        val subscriptionId = requireNotNull(waiting.root.id)

        assertThat(cancelBillingSubscriptionService(waiting.cancel).cancelAtPeriodEnd).isTrue()
        recoverBillingTickService(waiting.end + Duration.ofMinutes(5))

        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(pastDue.cancelAtPeriodEnd).isTrue()
        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))

        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(cycles.findOpenBySubscriptionId(subscriptionId)).isNull()
        assertThat(pg.approvals).hasSize(1)
    }

    @Test
    fun `갱신 결과를 기다리는 동안 보낸 해지의 재전송은 승인 뒤 재개를 덮지 않는다`() {
        val team = scenario.team()
        val waiting = waitingRenewal(team, ScriptedBillingProvider.Charge.LOSE_RESPONSE)
        val subscriptionId = requireNotNull(waiting.root.id)
        cancelBillingSubscriptionService(waiting.cancel)
        recoverBillingTickService(waiting.end + Duration.ofMinutes(5))
        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        resumeBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "resume-after-renewal", renewed.version),
        )

        val replayed = cancelBillingSubscriptionService(waiting.cancel)

        assertThat(replayed.cancelAtPeriodEnd).isFalse()
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).cancelAtPeriodEnd).isFalse()
    }

    /**
     * APP-1629. 다시 청구해 볼 만한 카드사 거절(나이스페이 3095)이면 카드를 지우지 않고 다음 날 같은 카드로 다시 청구할 시각만 남긴다. 그 시각에
     * 갱신 tick 이 같은 회차에 새 시도를 만들고, 승인되면 원래 예정 기간으로 ACTIVE 가 된다.
     */
    @Test
    fun `카드사 거절이면 카드를 남기고 다음 날 같은 카드로 다시 청구해 승인되면 원래 예정 기간으로 ACTIVE 가 된다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        assertThat(pastDue.root.autoRetries).isEqualTo(1)
        assertThat(retryAt).isBetween(pastDue.end + Duration.ofDays(1), pastDue.end + Duration.ofDays(1).plusMinutes(1))
        val card = jdbcTemplate.queryForMap(
            "SELECT status, key_deletion_requested_at FROM billing_payment_methods WHERE subscription_id = ?",
            subscriptionId,
        )
        assertThat(card["status"]).isEqualTo("ACTIVE")
        assertThat(card["key_deletion_requested_at"]).isNull()
        assertThat(count("notifications WHERE type = '$PAYMENT_DECLINED' AND payload::text LIKE '%autoRetry%true%'"))
            .isEqualTo(1)

        // 시각 전에는 다시 보내지 않는다
        runBillingRenewalTickService(retryAt - TICK)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId)).hasSize(1)
        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.autoRetryAt).isNull()
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.SUCCEEDED)
        assertThat(pg.chargeRequests.get()).isEqualTo(3)
    }

    /** 다시 청구해도 계속 거절되면 정해 둔 횟수(2)까지만 보내고 카드를 지운다. 유예가 끝나면 미납 종료다. */
    @Test
    fun `다시 청구가 정해 둔 횟수까지 모두 거절되면 카드를 지우고 유예 끝에 미납 종료한다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team, declines = 1 + properties.renewalRetries)
        val subscriptionId = requireNotNull(pastDue.root.id)

        var root = pastDue.root
        repeat(properties.renewalRetries) {
            val at = requireNotNull(root.autoRetryAt)
            runBillingRenewalTickService(at)
            runBillingTickService(at + TICK)
            root = requireNotNull(subscriptions.findById(subscriptionId))
            assertThat(root.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        }

        assertThat(root.autoRetryAt).isNull()
        assertThat(root.autoRetries).isEqualTo(properties.renewalRetries)
        assertThat(root.pastDueEndsAt).isEqualTo(pastDue.root.pastDueEndsAt)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId)).hasSize(1 + properties.renewalRetries)
            .allMatch { it.status == AttemptStatus.FAILED }
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT key_deletion_requested_at FROM billing_payment_methods WHERE subscription_id = ?",
                Timestamp::class.java,
                subscriptionId,
            ),
        ).isNotNull()
        // 알림은 처음 미납이 될 때 한 번뿐이다
        assertThat(count("notifications WHERE type = '$PAYMENT_DECLINED'")).isEqualTo(1)

        runBillingRenewalTickService(requireNotNull(root.pastDueEndsAt) + TICK)
        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(pg.chargeRequests.get()).isEqualTo(2 + properties.renewalRetries)
    }

    /** 미납 중 새 카드를 등록하면 예약된 자동 재시도를 지우고 새 카드로 바로 한 번만 청구한다. 예약 시각이 와도 더 보내지 않는다. */
    @Test
    fun `미납 중 새 카드를 등록하면 예약된 자동 재시도 대신 새 카드로 바로 한 번만 청구한다`() {
        val team = scenario.team(admins = 2)
        val pastDue = retryablePastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        val newPayer = team.adminIds.last()

        val setupId = scenario.create(team, newPayer, purpose = SetupPurpose.REPLACE).setupId
        scenario.submit(team, setupId, newPayer)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).autoRetryAt).isNull()
        runBillingTickService()
        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.SUCCEEDED)
        assertThat(requireNotNull(methods.findActiveBySubscriptionId(subscriptionId)).payerUserId).isEqualTo(newPayer)
    }

    /** 자동 재시도를 만든 뒤 실행 tick 이 유예가 끝나서야 깨어나면 보내지 않고 닫는다. 그다음 갱신 tick 이 미납 종료로 닫는다. */
    @Test
    fun `유예가 끝난 뒤에야 실행 tick 이 깨어나면 자동 재시도를 보내지 않고 미납 종료한다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        runBillingRenewalTickService(requireNotNull(pastDue.root.autoRetryAt))
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.PENDING)
        val late = requireNotNull(pastDue.root.pastDueEndsAt) + Duration.ofHours(1)

        runBillingTickService(late)
        runBillingRenewalTickService(late + TICK)

        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(
            attempts.findAllByCycleId(pastDue.renewalId).last().errorCode,
        ).isEqualTo(ChargeAttemptHandler.PAST_DUE_EXPIRED)
        assertThat(
            requireNotNull(subscriptions.findById(subscriptionId)).closedReason,
        ).isEqualTo(SubscriptionClosedReason.UNPAID)
    }

    /**
     * 자동 재시도가 나가 결과를 모르는 동안 새 카드가 발급되면 새 카드 청구는 슬롯이 차 건너뛴다. 그 재시도가 조회로 거절 확정되면 새 카드로
     * 같은 회차를 이어 청구한다. 이미 보낸 재시도는 다시 보내지 않는다.
     */
    @Test
    fun `자동 재시도가 결과 불명인 동안 등록한 새 카드는 그 재시도가 거절로 확정되면 이어서 청구한다`() {
        val team = scenario.team(admins = 2)
        val pastDue = retryablePastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        val newPayer = team.adminIds.last()
        val setupId = scenario.create(team, newPayer, purpose = SetupPurpose.REPLACE).setupId
        pg.nextIssue(ScriptedBillingProvider.Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(team, setupId, newPayer) }
        pg.awaitHeld()

        // 발급 응답을 기다리는 동안 자동 재시도가 옛 카드로 나가 결과를 모른다
        pg.nextCharge(ScriptedBillingProvider.Charge.UNKNOWN_THEN_DECLINED)
        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).last().status).isEqualTo(AttemptStatus.UNKNOWN)
        pg.release()
        submitted.get(10, TimeUnit.SECONDS)
        // 슬롯이 차 있어 새 카드 청구를 건너뛰었다
        assertThat(attempts.findAllByCycleId(pastDue.renewalId)).hasSize(2)
        recoverBillingTickService(retryAt + Duration.ofMinutes(5))
        runBillingTickService(retryAt + Duration.ofMinutes(6))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.FAILED, AttemptStatus.SUCCEEDED)
        assertThat(requireNotNull(methods.findActiveBySubscriptionId(subscriptionId)).payerUserId).isEqualTo(newPayer)
        assertThat(pg.chargeRequests.get()).isEqualTo(4)
    }

    /** 재시도를 만든 뒤 같은 회차의 앞선 시도가 모순(늦은 승인 등)으로 격리되면 보내지 않는다. 사람이 볼 때까지 그 회차로 돈을 더 받지 않는다. */
    @Test
    fun `같은 회차의 앞선 시도가 수동 확인으로 격리되면 만들어 둔 자동 재시도를 보내지 않는다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        runBillingRenewalTickService(retryAt)
        val first = attempts.findAllByCycleId(pastDue.renewalId).first()
        jdbcTemplate.update("UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?", first.id)

        runBillingTickService(retryAt + TICK)

        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).last().errorCode)
            .isEqualTo(ChargeAttemptHandler.CYCLE_UNDER_REVIEW)
    }

    /** 다시 청구해 볼 만한 카드사 거절(3095)로 미납 유예에 둔다. 갱신 청구부터 [declines] 번을 그 거절로 답한다. */
    private fun retryablePastDue(team: BillingScenario.Team, declines: Int = 1): PastDue {
        val purchased = purchased(team)
        val subscriptionId = requireNotNull(purchased.id)
        val end = endedInPast(purchased)
        repeat(declines) { pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE_RETRYABLE) }
        runBillingRenewalTickService(end)
        val renewalId = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId)?.id)
        runBillingTickService(end + TICK)
        val root = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        return PastDue(root, end, renewalId)
    }

    private data class PastDue(val root: Subscription, val end: Instant, val renewalId: String)

    /** 벽시계로 기간이 끝난 구독의 갱신을 열고 확정 거절해 미납 유예로 둔다. 카드 등록·명령은 벽시계로 본다. */
    private fun pastDue(team: BillingScenario.Team): PastDue {
        val purchased = purchased(team)
        val subscriptionId = requireNotNull(purchased.id)
        val end = endedInPast(purchased)
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        val renewalId = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId)?.id)
        runBillingTickService(end + TICK)
        val root = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        return PastDue(root, end, renewalId)
    }

    private data class WaitingRenewal(
        val root: Subscription,
        val end: Instant,
        val cancel: ChangeBillingSubscriptionCommand,
    )

    /** 벽시계로 기간이 끝난 구독의 갱신을 열고 승인 결과를 모르게(UNKNOWN) 둔다. 명령은 벽시계로 보므로 기간을 지난 시각으로 옮긴다. */
    private fun waitingRenewal(team: BillingScenario.Team, charge: ScriptedBillingProvider.Charge): WaitingRenewal {
        val purchased = purchased(team)
        val subscriptionId = requireNotNull(purchased.id)
        val end = endedInPast(purchased)
        pg.nextCharge(charge)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        assertThat(
            attempts.findAllByCycleId(requireNotNull(renewal.id)).single().status,
        ).isEqualTo(AttemptStatus.UNKNOWN)
        val root = requireNotNull(subscriptions.findById(subscriptionId))
        return WaitingRenewal(
            root,
            end,
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-while-waiting", root.version),
        )
    }

    /**
     * 명령·새 구매는 벽시계로 본다. 첫 기간을 첫 승인 시각(기준점)에 끝나는 지난 기간으로 옮겨, 그 기간이 실제로 끝난 뒤처럼 만든다. 끝을
     * 기준 시각에 두어야 다음 예정 기간이 그 끝에서 이어진다. 기간 끝을 돌려준다.
     */
    private fun endedInPast(root: Subscription): Instant {
        val end = requireNotNull(root.currentPeriod).start
        val past = BillingPeriod(end - Duration.ofDays(30), end)
        listOf(
            "billing_subscriptions SET current_period_start = ?, current_period_end = ? WHERE id = ?",
            "billing_entitlement_grants SET starts_at = ?, ends_at = ? WHERE subscription_id = ?",
        )
            .forEach {
                jdbcTemplate.update("UPDATE $it", Timestamp.from(past.start), Timestamp.from(past.end), root.id)
            }
        return end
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

        /** 미납 유예(3일)보다 긴 시간. 결과 대기 지급은 이 시각과 무관하게 cycle 이 열려 있는 동안 유효하다. */
        val OLD_PAST_DUE_GRACE: Duration = Duration.ofDays(7)

        const val ENDED_UNPAID = "SUBSCRIPTION_ENDED_UNPAID"
        const val PAYMENT_DECLINED = "SUBSCRIPTION_PAYMENT_DECLINED"
    }
}
