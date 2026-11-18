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
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundStatus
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
import com.heymoa.support.billing.SteppedClock
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.fixture.BillingFixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class RunBillingRenewalTickServiceIT(
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val resumeBillingSubscriptionService: ResumeBillingSubscriptionService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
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
    private val pause: ChargeSendPause,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val refunds: RefundRepository,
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
        assertThat(runBillingRenewalTickService(period.end + Duration.ofDays(4))).isZero()
        assertThat(count("billing_cycles")).isEqualTo(2)
    }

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
        runBillingRenewalTickService(end)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(waiting.id))).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)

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

    @Test
    fun `진전시킬 수 없는 구독 10개가 후보 앞에 있어도 뒤 구독의 갱신을 연다`() {
        val stalled = List(10) { purchased(scenario.team()) }
        val last = purchased(scenario.team())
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
        assertThat(grants.findEffective(requireNotNull(root.id), end + TICK + TICK)).isEmpty()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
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
    fun `갱신 승인이 확정 거절되면 미납 유예로 두고 Pro 를 이으며 ADMIN 마다 알림과 메일을 남긴다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val subscriptionId = requireNotNull(root.id)
        val end = endedInPast(root)
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)

        runBillingRenewalTickService(end)
        val renewalId = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId)?.id)
        runBillingTickService(end + TICK)

        val pastDue = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(pastDue.pastDueEndsAt).isBetween(
            end + TICK + properties.pastDueGrace,
            end + Duration.ofDays(3).plusMinutes(1),
        )
        assertThat(properties.pastDueGrace).isEqualTo(Duration.ofDays(3))
        assertThat(requireNotNull(cycles.findById(renewalId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(attempts.findAllByCycleId(renewalId).single().status).isEqualTo(AttemptStatus.FAILED)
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
        runBillingRenewalTickService(end + Duration.ofDays(1))
        runBillingTickService(end + Duration.ofDays(1))
        recoverBillingTickService(end + Duration.ofDays(1))
        recoverBillingChargeTickService(end + Duration.ofDays(1))
        assertThat(pg.chargeRequests.get()).isEqualTo(2)
        assertThat(count("billing_cycles")).isEqualTo(2)
    }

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
        val completed = scenario.status(team, setupId, newPayer)
        assertThat(completed.status).isEqualTo(SetupProgress.COMPLETED)
        assertThat(completed.originAttempt?.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(completed.originAttempt?.cycleId).isEqualTo(pastDue.renewalId)
        assertThat(completed.paidPeriod).isEqualTo(pastDue.root.nextPeriod())
    }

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

        recoverBillingChargeTickService(endsAt + Duration.ofDays(1))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(count("notifications WHERE type = '$ENDED_UNPAID'")).isZero()
    }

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
        assertThat(cancelBillingSubscriptionService(change("cancel")).status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(count("notifications WHERE type = '$ENDED_UNPAID'")).isZero()
    }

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
        pg.clock = shiftedTo(end + TICK)
        runBillingRenewalTickService(end)
        runBillingTickService(end + TICK)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)

        runBillingRenewalTickService(end + OLD_PAST_DUE_GRACE + Duration.ofDays(1))
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        val waiting = grants.findEffective(subscriptionId, end + Duration.ofDays(40)).map { it.sourceKind }
        assertThat(waiting).contains(GrantSourceKind.RENEWAL_PENDING)
        recoverBillingChargeTickService(end + OLD_PAST_DUE_GRACE + Duration.ofDays(1))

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
        val later = end + Duration.ofDays(5)
        runBillingRenewalTickService(later)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(grants.findEffective(subscriptionId, later).map { it.sourceKind })
            .contains(GrantSourceKind.RENEWAL_PENDING)

        recoverBillingChargeTickService(later)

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

        recoverBillingChargeTickService(end + Duration.ofDays(1))

        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(attempts.findAllByCycleId(renewalId).single().status).isEqualTo(AttemptStatus.FAILED)
        assertDeclinedNotified(team, renewalId)
    }

    private fun assertEndedUnpaidNotified(team: BillingScenario.Team, cycleId: String) =
        assertAdminsNotified(team, cycleId, ENDED_UNPAID)

    private fun assertDeclinedNotified(team: BillingScenario.Team, cycleId: String) {
        assertAdminsNotified(team, cycleId, PAYMENT_DECLINED)
        val mails = jdbcTemplate.queryForList(
            "SELECT aggregate_id, payload->>'recipientUserId' AS recipient FROM outbox_events WHERE event_type = ?",
            "PAYMENT_DECLINED_MAIL_REQUESTED",
        )
        assertThat(mails.map { it["recipient"] }).containsExactlyInAnyOrderElementsOf(team.adminIds)
        assertThat(mails).allSatisfy { assertThat(it["aggregate_id"]).isEqualTo(cycleId) }
    }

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
        if (cancel.isFailure) {
            assertThat(
                cancel.exceptionOrNull(),
            ).isInstanceOf(BillingStateChangedException::class.java)
        }
        assertThat(resume.exceptionOrNull()).isInstanceOf(BillingStateChangedException::class.java)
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
        recoverBillingChargeTickService(waiting.end + Duration.ofMinutes(5))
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
    fun `갱신은 60초 뒤에도 못 찾음이면 망취소 없이 같은 주문번호로 한 번만 다시 보내고 중복 거절이면 조회로 확정한다`() {
        val team = scenario.team()
        val lost = lostRenewal(team)
        val charges = pg.chargeRequests.get()

        MeterCapture().use { meters ->
            LogCapture(ChargeAttemptHandler::class).use { log ->
                listOf(30L, 60L, 180L, 600L).forEach {
                    recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(it))
                }

                assertThat(log.lines("결제 갱신 같은 주문 재전송 완료")).singleElement().asString()
                    .contains("attemptId=${lost.attemptId}", "result=ChargeUnknown")
            }
            assertThat(meters.counter(BillingMetrics.CHARGE_RESEND_RESULTS, "outcome", BillingMetrics.UNKNOWN))
                .isEqualTo(1.0)
        }
        assertThat(pg.netCancelRequests.get()).isZero()
        assertThat(pg.chargeRequests.get()).isEqualTo(charges + 1)
        val sameOrder = pg.sentCharges.filter { it.orderId == lost.orderId }
        assertThat(sameOrder).hasSize(2)
        assertThat(sameOrder.map { it.amountKrw to it.billingKey.reveal() }.distinct()).hasSize(1)
        val waiting = lostAttempt(lost)
        assertThat(waiting.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(waiting.firstDispatchedAt).isEqualTo(lost.sent)
        assertThat(waiting.resentAt).isNotNull()
        assertThat(rootOf(lost).status).isEqualTo(SubscriptionStatus.ACTIVE)

        pg.approvals[ScriptedBillingProvider.Effect(lost.orderId, waiting.amountKrw)] =
            ChargeApproved("pay-original", Instant.now(), waiting.amountKrw)
        recoverBillingChargeTickService(lost.sent + Duration.ofMinutes(20))

        assertThat(lostAttempt(lost).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(rootOf(lost).currentPeriod).isEqualTo(lost.waiting.root.nextPeriod())
        assertThat(pg.chargeRequests.get()).isEqualTo(charges + 1)
    }

    @Test
    fun `다시 보낸 같은 주문번호가 승인되면 예정 기간으로 갱신한다`() {
        val team = scenario.team()
        val lost = lostRenewal(team)
        pg.resend = ScriptedBillingProvider.Resend.APPROVE

        recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(60))

        assertThat(lostAttempt(lost).status).isEqualTo(AttemptStatus.SUCCEEDED)
        val renewed = rootOf(lost)
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(lost.waiting.root.nextPeriod())
        assertThat(pg.approvals).hasSize(2)
    }

    @Test
    fun `다시 보낸 요청이 카드 거절이어도 원 주문을 다시 조회해 승인이면 승인으로 반영하고 미납으로 보내지 않는다`() {
        val team = scenario.team()
        val lost = lostRenewal(team, ScriptedBillingProvider.Charge.LOSE_RESPONSE)
        pg.lookupVisible = false
        pg.resend = ScriptedBillingProvider.Resend.DECLINE
        pg.onFindCharge = { if (pg.sentCharges.count { it.orderId == lost.orderId } >= 2) pg.lookupVisible = true }

        recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(60))

        assertThat(lostAttempt(lost).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(rootOf(lost).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(count("notifications WHERE type = '$PAYMENT_DECLINED'")).isZero()
        assertThat(count("billing_payment_methods WHERE key_deletion_requested_at IS NOT NULL")).isZero()
        assertThat(pg.approvals).hasSize(2)
    }

    @Test
    fun `다시 보낸 요청이 카드 거절이고 원 주문도 없으면 그때 미납 유예로 들어가 알림을 내고 같은 카드 재시도를 예약한다`() {
        val team = scenario.team(admins = 2)
        val lost = lostRenewal(team)
        pg.resend = ScriptedBillingProvider.Resend.DECLINE

        recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(60))

        val failed = lostAttempt(lost)
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(failed.errorCode).isEqualTo("3095")
        val pastDue = rootOf(lost)
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(pastDue.autoRetryAt).isNotNull()
        assertDeclinedNotified(team, failed.cycleId)
    }

    @Test
    fun `다시 보낸 요청이 카드 거절인데 원 주문 재조회가 PG 에 닿지 못하면 거절로 닫지 않고 결과 불명으로 조회를 잇는다`() {
        val team = scenario.team()
        val lost = lostRenewal(team)
        pg.resend = ScriptedBillingProvider.Resend.DECLINE
        pg.onFindCharge = { pg.lookupFails = pg.sentCharges.count { it.orderId == lost.orderId } >= 2 }

        recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(60))

        val waiting = lostAttempt(lost)
        assertThat(waiting.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(waiting.resentAt).isNotNull()
        assertThat(rootOf(lost).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(count("notifications WHERE type = '$PAYMENT_DECLINED'")).isZero()

        pg.onFindCharge = {}
        pg.lookupFails = false
        pg.approvals[ScriptedBillingProvider.Effect(lost.orderId, waiting.amountKrw)] =
            ChargeApproved("pay-original", Instant.now(), waiting.amountKrw)
        recoverBillingChargeTickService(lost.sent + Duration.ofMinutes(20))

        assertThat(lostAttempt(lost).status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.sentCharges.count { it.orderId == lost.orderId }).isEqualTo(2)
    }

    @Test
    fun `다시 보낸 요청이 PG 에 닿지 않았으면 원 전송 기록을 지키고 결과 대기로 두며 다시 보내지 않는다`() {
        val team = scenario.team()
        val lost = lostRenewal(team)
        pg.resend = ScriptedBillingProvider.Resend.NOT_SENT
        val charges = pg.chargeRequests.get()

        listOf(60L, 180L, 360L).forEach { recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(it)) }

        val waiting = lostAttempt(lost)
        assertThat(waiting.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(waiting.firstDispatchedAt).isEqualTo(lost.sent)
        assertThat(waiting.resentAt).isNotNull()
        assertThat(pg.chargeRequests.get()).isEqualTo(charges + 1)
        assertThat(pg.findRequests.get()).isEqualTo(3)
    }

    @Test
    fun `재전송 의도를 남긴 뒤 죽었으면 다시 집어도 같은 주문번호를 또 보내지 않는다`() {
        val team = scenario.team()
        val lost = lostRenewal(team)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET resent_at = ? WHERE id = ?",
            Timestamp.from(lost.sent + Duration.ofSeconds(60)),
            lost.attemptId,
        )
        val charges = pg.chargeRequests.get()

        listOf(60L, 180L).forEach { recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(it)) }

        assertThat(pg.chargeRequests.get()).isEqualTo(charges)
        assertThat(lostAttempt(lost).status).isEqualTo(AttemptStatus.UNKNOWN)
    }

    @Test
    fun `첫 전송과 KST 날짜가 바뀌었으면 다시 보내지 않는다`() {
        val team = scenario.team()
        val beforeMidnight = LocalDate.now(
            BillingAnchor.SEOUL,
        ).atTime(23, 59, 30).atZone(BillingAnchor.SEOUL).toInstant()
        val lost = lostRenewal(team, sent = beforeMidnight)
        val charges = pg.chargeRequests.get()

        recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(61))

        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(pg.chargeRequests.get()).isEqualTo(charges)
        assertThat(lostAttempt(lost).resentAt).isNull()
        assertThat(lostAttempt(lost).status).isEqualTo(AttemptStatus.UNKNOWN)
    }

    @Test
    fun `결제 수단이 바뀌었거나 청구가 멈췄거나 해지를 예약했거나 수동 확인이 걸렸거나 구독이 끝났거나 회차가 닫혔으면 다시 보내지 않는다`() {
        listOf(
            "UPDATE billing_payment_methods SET status = 'RETIRED' WHERE id = " +
                "(SELECT payment_method_id FROM billing_payment_attempts WHERE id = ?)",
            "UPDATE billing_subscriptions SET accept_new_grants = false WHERE id = " +
                "(SELECT subscription_id FROM billing_payment_attempts WHERE id = ?)",
            "UPDATE billing_subscriptions SET cancel_at_period_end = true WHERE id = " +
                "(SELECT subscription_id FROM billing_payment_attempts WHERE id = ?)",
            "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?",
            "UPDATE billing_subscriptions SET status = 'ENDED', closed_reason = 'REFUNDED' WHERE id = " +
                "(SELECT subscription_id FROM billing_payment_attempts WHERE id = ?)",
            "UPDATE billing_cycles SET status = 'ABANDONED' WHERE id = " +
                "(SELECT cycle_id FROM billing_payment_attempts WHERE id = ?)",
        ).forEach { blocker ->
            pause.recordSettled()
            val lost = lostRenewal(scenario.team())
            jdbcTemplate.update(blocker, lost.attemptId)
            val charges = pg.chargeRequests.get()

            recoverBillingChargeTickService(lost.sent + Duration.ofSeconds(60))

            assertThat(pg.chargeRequests.get()).`as`(blocker).isEqualTo(charges)
            assertThat(lostAttempt(lost).resentAt).`as`(blocker).isNull()
            assertThat(lostAttempt(lost).status).`as`(blocker).isEqualTo(AttemptStatus.UNKNOWN)
        }
    }

    @Test
    fun `재전송 직전의 KST 날짜와 1시간 창은 구독·시도 잠금을 잡은 뒤의 시각으로 다시 본다`() {
        val midnight = LocalDate.now(BillingAnchor.SEOUL).plusDays(1).atStartOfDay(BillingAnchor.SEOUL).toInstant()
        val noon = LocalDate.now(BillingAnchor.SEOUL).atTime(12, 0).atZone(BillingAnchor.SEOUL).toInstant()
        listOf(
            Triple(midnight - properties.netCancelAfter - TICK, midnight - TICK, midnight + TICK),
            Triple(noon, noon + properties.netCancelWindow - TICK, noon + properties.netCancelWindow + TICK),
        ).forEach { (sent, at, afterLocks) ->
            pause.recordSettled()
            val lost = lostRenewal(scenario.team(), sent = sent)
            val clock = SteppedClock(at)
            val charges = pg.chargeRequests.get()

            val tick = transactionTemplate.execute {
                jdbcTemplate.queryForList(
                    "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                    lost.waiting.root.id,
                )
                val tick = CompletableFuture.supplyAsync { recoverBillingChargeTickService(clock) }
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
                clock.now = afterLocks
                tick
            }
            requireNotNull(tick).get(20, TimeUnit.SECONDS)

            assertThat(pg.chargeRequests.get()).`as`(sent.toString()).isEqualTo(charges)
            assertThat(lostAttempt(lost).resentAt).`as`(sent.toString()).isNull()
            assertThat(lostAttempt(lost).status).`as`(sent.toString()).isEqualTo(AttemptStatus.UNKNOWN)
        }
    }

    @Test
    fun `갱신 결과를 기다리는 동안 해지를 예약해도 거절로 확정되면 미납 유예이고 유예 끝에 미납 종료다`() {
        val team = scenario.team()
        val waiting = waitingRenewal(team, ScriptedBillingProvider.Charge.UNKNOWN_THEN_DECLINED)
        val subscriptionId = requireNotNull(waiting.root.id)

        assertThat(cancelBillingSubscriptionService(waiting.cancel).cancelAtPeriodEnd).isTrue()
        recoverBillingChargeTickService(waiting.end + Duration.ofMinutes(5))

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
        recoverBillingChargeTickService(waiting.end + Duration.ofMinutes(5))
        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        resumeBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "resume-after-renewal", renewed.version),
        )

        val replayed = cancelBillingSubscriptionService(waiting.cancel)

        assertThat(replayed.cancelAtPeriodEnd).isFalse()
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).cancelAtPeriodEnd).isFalse()
    }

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
        assertThat(count("notifications WHERE type = '$PAYMENT_DECLINED'")).isEqualTo(1)

        runBillingRenewalTickService(requireNotNull(root.pastDueEndsAt) + TICK)
        val ended = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(pg.chargeRequests.get()).isEqualTo(2 + properties.renewalRetries)
    }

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

        pg.nextCharge(ScriptedBillingProvider.Charge.UNKNOWN_THEN_DECLINED)
        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).last().status).isEqualTo(AttemptStatus.UNKNOWN)
        pg.release()
        submitted.get(10, TimeUnit.SECONDS)
        assertThat(attempts.findAllByCycleId(pastDue.renewalId)).hasSize(2)
        recoverBillingChargeTickService(retryAt + Duration.ofMinutes(5))
        runBillingTickService(retryAt + Duration.ofMinutes(6))

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        assertThat(attempts.findAllByCycleId(pastDue.renewalId).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.FAILED, AttemptStatus.SUCCEEDED)
        assertThat(requireNotNull(methods.findActiveBySubscriptionId(subscriptionId)).payerUserId).isEqualTo(newPayer)
        assertThat(pg.chargeRequests.get()).isEqualTo(4)
    }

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

    @Test
    fun `재청구가 승인된 뒤 거절로 닫은 앞 갱신 시도에 늦은 승인이 와도 그 시도만 환불하고 재청구가 결제한 회차·구독·지급·카드는 그대로다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)
        val (declined, retried) = attempts.findAllByCycleId(pastDue.renewalId)
        assertThat(retried.status).isEqualTo(AttemptStatus.SUCCEEDED)

        approveLate(declined, retryAt + Duration.ofMinutes(1))
        runBillingTickService(retryAt + Duration.ofMinutes(2))

        assertLateApprovalRefunded(declined)
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.PAID)
        val root = requireNotNull(subscriptions.findById(requireNotNull(pastDue.root.id)))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(root.currentPaidCycleId).isEqualTo(pastDue.renewalId)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(retried.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(count("billing_payment_methods WHERE status = 'ACTIVE' AND key_deletion_requested_at IS NULL"))
            .isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT payload->>'proEnded' FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED_MAIL_REQUESTED'",
                String::class.java,
            ),
        ).isEqualTo("false")
    }

    @Test
    fun `거절로 닫은 앞 갱신 시도의 늦은 승인 환불이 결과 불명이어도 재청구가 결제한 구독은 다음 갱신 회차를 연다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)
        val (declined, retried) = attempts.findAllByCycleId(pastDue.renewalId)
        assertThat(retried.status).isEqualTo(AttemptStatus.SUCCEEDED)
        pg.nextCancel(ScriptedBillingProvider.Cancel.LOSE_RESPONSE)
        approveLate(declined, retryAt + Duration.ofMinutes(1))
        runBillingTickService(retryAt + Duration.ofMinutes(2))
        assertThat(refunds.findLatestByAttemptId(requireNotNull(declined.id))?.status).isEqualTo(RefundStatus.UNKNOWN)
        assertThat(attempts.existsUnsettledBySubscriptionId(subscriptionId)).isFalse()

        val nextEnd = requireNotNull(requireNotNull(subscriptions.findById(subscriptionId)).currentPeriod).end
        runBillingRenewalTickService(nextEnd)

        val next = requireNotNull(cycles.findOpenBySubscriptionId(subscriptionId))
        assertThat(next.kind).isEqualTo(CycleKind.RENEWAL)
        assertThat(next.id).isNotEqualTo(pastDue.renewalId)
        assertThat(requireNotNull(subscriptions.findById(subscriptionId)).status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(refunds.findLatestByAttemptId(requireNotNull(declined.id))?.status).isEqualTo(RefundStatus.UNKNOWN)
    }

    @Test
    fun `거절로 닫은 갱신 시도에 늦은 승인이 와도 미납 유예와 자동 재시도 예약은 그대로이고 재시도가 새 주문번호로 승인된다`() {
        val team = scenario.team()
        val pastDue = retryablePastDue(team)
        val subscriptionId = requireNotNull(pastDue.root.id)
        val retryAt = requireNotNull(pastDue.root.autoRetryAt)
        val declined = attempts.findAllByCycleId(pastDue.renewalId).single()

        approveLate(declined, pastDue.end + Duration.ofMinutes(1))

        val waiting = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(waiting.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(waiting.autoRetryAt).isEqualTo(retryAt)
        assertThat(waiting.autoRetries).isEqualTo(pastDue.root.autoRetries)
        assertThat(requireNotNull(attempts.findById(requireNotNull(declined.id))).requiresManualReview).isFalse()
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.OPEN)

        runBillingRenewalTickService(retryAt)
        runBillingTickService(retryAt + TICK)

        val renewed = requireNotNull(subscriptions.findById(subscriptionId))
        assertThat(renewed.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(renewed.currentPeriod).isEqualTo(pastDue.root.nextPeriod())
        val tried = attempts.findAllByCycleId(pastDue.renewalId)
        assertThat(tried.map { it.status }).containsExactly(AttemptStatus.FAILED, AttemptStatus.SUCCEEDED)
        assertThat(tried[1].orderId).isNotEqualTo(declined.orderId)
        assertLateApprovalRefunded(declined)
        assertThat(requireNotNull(cycles.findById(pastDue.renewalId)).status).isEqualTo(CycleStatus.PAID)
    }

    private fun approveLate(declined: PaymentAttempt, at: Instant) {
        val approved = ChargeApproved("pay-late-${declined.id}", at, declined.amountKrw)
        pg.approvals[ScriptedBillingProvider.Effect(declined.orderId, declined.amountKrw)] = approved
        val current = requireNotNull(attempts.findById(requireNotNull(declined.id)))
        applyChargeResultHandler.apply(requireNotNull(current.id), current.claimGeneration, approved, at)
    }

    private fun assertLateApprovalRefunded(declined: PaymentAttempt) {
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(declined.id)))
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.reasonCode).isEqualTo("APPROVED_AFTER_DECLINE")
        val after = requireNotNull(attempts.findById(requireNotNull(declined.id)))
        assertThat(after.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(after.errorCode).isEqualTo(declined.errorCode)
        assertThat(after.paymentKey).isEqualTo("pay-late-${declined.id}")
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(declined.id))).isNull()
    }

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

    private data class LostRenewal(
        val waiting: WaitingRenewal,
        val attemptId: String,
        val orderId: String,
        val sent: Instant,
    )

    private fun lostRenewal(
        team: BillingScenario.Team,
        charge: ScriptedBillingProvider.Charge = ScriptedBillingProvider.Charge.UNKNOWN_NO_EFFECT,
        sent: Instant = LocalDate.now(BillingAnchor.SEOUL).atTime(12, 0).atZone(BillingAnchor.SEOUL).toInstant(),
    ): LostRenewal {
        val waiting = waitingRenewal(team, charge)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(waiting.root.id)))
        val attempt = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET first_dispatched_at = ?, next_attempt_at = ? WHERE id = ?",
            Timestamp.from(sent),
            Timestamp.from(sent),
            attempt.id,
        )
        return LostRenewal(waiting, requireNotNull(attempt.id), attempt.orderId, sent)
    }

    private fun lostAttempt(lost: LostRenewal) = requireNotNull(attempts.findById(lost.attemptId))

    private fun rootOf(lost: LostRenewal) = requireNotNull(subscriptions.findById(requireNotNull(lost.waiting.root.id)))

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
        val TICK: Duration = Duration.ofSeconds(1)

        val OLD_PAST_DUE_GRACE: Duration = Duration.ofDays(7)

        const val ENDED_UNPAID = "SUBSCRIPTION_ENDED_UNPAID"
        const val PAYMENT_DECLINED = "SUBSCRIPTION_PAYMENT_DECLINED"
    }
}
