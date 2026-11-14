package com.heymoa.billing.application

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.exception.BillingCardRateLimitedException
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.application.ProductEventName
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.RecordedBillingWakes
import com.heymoa.support.billing.RecordedProductEvents
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.billing.ScriptedBillingProvider.Issue
import com.heymoa.support.fixture.BillingFixtures
import com.heymoa.workspace.application.DeleteWorkspaceService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 카드 제출(APP-1600): 선점 TX → 빌키 발급(TX 밖, 한 번) → 결과 TX. 시험 PG 대역은 카드 정보를 담아 두지 않는다. */
class SubmitBillingCardServiceIT(
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val cancelBillingSetupService: CancelBillingSetupService,
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val cycles: CycleRepository,
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val wakes: RecordedBillingWakes,
    private val jdbcTemplate: JdbcTemplate,
    private val productEvents: RecordedProductEvents,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        wakes.reset()
        productEvents.clear()
    }

    @AfterEach
    fun verifyPg() {
        pg.release()
        pg.verifyNoCallInTransaction()
    }

    @Test
    fun `카드를 제출하면 발급된 키로 수단을 만들고 첫 승인을 예약한다`() {
        val team = scenario.team()
        val created = scenario.create(team)

        val view = scenario.submit(team, created.setupId)

        assertThat(view.setupStatus).isEqualTo(SetupStatus.ISSUED)
        val setup = requireNotNull(setups.findById(created.setupId))
        val method = requireNotNull(methods.findById(requireNotNull(setup.issuedMethodId)))
        assertThat(method.status).isEqualTo(MethodStatus.ACTIVE)
        assertThat(method.maskedCard?.number).isEqualTo("****" + BillingScenario.CARD_NUMBER.takeLast(4))
        assertThat(pg.sentIssues).containsExactly(created.setupId)
        assertThat(attempts.findAllByCycleId(requireNotNull(setup.purchaseCycleId)).map { it.status })
            .containsExactly(AttemptStatus.PENDING)
        assertThat(pg.chargeRequests.get()).isZero()
    }

    @Test
    fun `첫 구매 제출은 결과 TX 가 커밋된 뒤 실행 tick 을 한 번 깨운다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        wakes.probe = {
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM billing_payment_attempts WHERE status = 'PENDING'",
                    Int::class.java,
                ),
            )
        }

        scenario.submit(team, created.setupId)

        // 다른 연결에서 PENDING 시도가 보였다 = 커밋 뒤에 깨웠다
        assertThat(wakes.seen).containsExactly(1)
    }

    @Test
    fun `카드 변경 제출·발급 거절·발급 결과 불명은 시도가 없어 깨우지 않는다`() {
        val team = scenario.team()
        purchased(team)
        wakes.reset()

        replaced(team, team.adminId)
        pg.nextIssue(Issue.REJECT)
        scenario.completed(scenario.team())
        pg.nextIssue(Issue.LOSE_RESPONSE)
        scenario.completed(scenario.team())

        assertThat(wakes.seen).isEmpty()
    }

    @Test
    fun `같은 등록의 동시 제출은 발급을 한 번만 보내고 나머지는 진행 중 상태를 받는다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        pg.nextIssue(Issue.HOLD)

        val first = CompletableFuture.supplyAsync { scenario.submit(team, created.setupId) }
        pg.awaitHeld()
        val second = scenario.submit(team, created.setupId)
        pg.release()

        assertThat(second.setupStatus).isEqualTo(SetupStatus.ISSUING)
        assertThat(first.get(10, TimeUnit.SECONDS).setupStatus).isEqualTo(SetupStatus.ISSUED)
        assertThat(pg.issueRequests.get()).isEqualTo(1)
        assertThat(count("billing_payment_methods")).isEqualTo(1)
    }

    @Test
    fun `발급 응답을 잃으면 다시 보내지 않고 결과 불명으로 닫으며 새 등록으로 다시 산다`() {
        val team = scenario.team()
        pg.nextIssue(Issue.LOSE_RESPONSE)
        val lost = scenario.create(team)

        val view = scenario.submit(team, lost.setupId)
        recoverBillingTickService(Instant.now() + Duration.ofMinutes(30))
        runBillingTickService()

        assertThat(view.setupStatus).isEqualTo(SetupStatus.ISSUE_UNKNOWN)
        assertThat(view.allowedActions).containsExactly(com.heymoa.billing.application.dto.BillingAction.START_PURCHASE)
        assertThat(pg.issueRequests.get()).isEqualTo(1)
        assertThat(count("billing_payment_methods")).isZero()
        assertThat(count("billing_payment_attempts")).isZero()

        scenario.completed(team)
        runBillingTickService()

        assertThat(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(pg.issuedKeys).hasSize(2)
        assertThat(pg.approvals).hasSize(1)
    }

    @Test
    fun `카드 정보는 결제 표 어디에도 남지 않는다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()

        val tables = jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() " +
                "AND table_name LIKE 'billing%'",
            String::class.java,
        )
        assertThat(tables).contains("billing_setups", "billing_payment_methods", "billing_payment_attempts")
        val dump = tables.joinToString("\n") { table ->
            jdbcTemplate.queryForList(
                "SELECT row_to_json(t)::text FROM $table t",
                String::class.java,
            ).joinToString("\n")
        }
        assertThat(dump).contains(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)?.id))
        assertThat(dump).doesNotContain(BillingScenario.CARD_NUMBER, "cardNo", "800101")
    }

    @Test
    fun `카드 제출과 거절 처리의 로그에 카드번호·비밀번호가 없다`() {
        val team = scenario.team()
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
        try {
            scenario.completed(team)
            pg.nextIssue(Issue.REJECT)
            scenario.completed(scenario.team())
        } finally {
            root.detachAppender(appender)
        }

        val lines = appender.list.map { it.formattedMessage + (it.throwableProxy?.message ?: "") }
        assertThat(lines).anyMatch { it.startsWith("결제 카드 발급 요청 접수 완료:") }
        assertThat(lines).noneMatch {
            it.contains(BillingScenario.CARD_NUMBER) || it.contains("passwordPrefix=") ||
                it.contains("cardPw") || it.contains("800101")
        }
    }

    @Test
    fun `한 사람의 카드 제출은 10분에 5회까지 PG 에 가고 넘으면 PG 를 부르지 않고 등록을 그대로 둔 채 거절한다`() {
        val team = scenario.team()
        rejectedSubmits(team, team.adminId, times = 5)
        val sixth = scenario.create(team)

        assertThatThrownBy { scenario.submit(team, sixth.setupId) }
            .isInstanceOf(BillingCardRateLimitedException::class.java)
        assertThat(pg.issueRequests.get()).isEqualTo(5)
        assertThat(requireNotNull(setups.findById(sixth.setupId)).status).isEqualTo(SetupStatus.CREATED)
        // 거절이 선점 TX 를 되돌려 등록은 그대로지만 사건은 남는다
        assertThat(rejections(team)).containsExactly(
            team.adminId to mapOf("purpose" to "purchase", "reason" to "rate_limited"),
        )
    }

    @Test
    fun `미정산 승인이 있는 공간의 카드 교체 제출은 PG 에 가지 않고 진행 중 거절 사건을 남긴다`() {
        val team = scenario.team()
        val root = purchased(team)
        val created = scenario.create(team, purpose = SetupPurpose.REPLACE)
        // 갱신 tick 이 PENDING 시도를 연다 — 미정산이다
        runBillingRenewalTickService(requireNotNull(root.currentPeriod).end)
        val issuesBefore = pg.issueRequests.get()

        assertThatThrownBy {
            scenario.submit(team, created.setupId)
        }.isInstanceOf(BillingInProgressException::class.java)
        assertThat(pg.issueRequests.get()).isEqualTo(issuesBefore)
        assertThat(requireNotNull(setups.findById(created.setupId)).status).isEqualTo(SetupStatus.CREATED)
        assertThat(rejections(team)).containsExactly(
            team.adminId to mapOf("purpose" to "replace", "reason" to "in_progress"),
        )
    }

    @Test
    fun `한 공간의 카드 제출은 사람이 달라도 1시간에 10회까지 PG 에 간다`() {
        val team = scenario.team(admins = 3)
        rejectedSubmits(team, team.adminIds[0], times = 5)
        rejectedSubmits(team, team.adminIds[1], times = 5)
        val eleventh = scenario.create(team, team.adminIds[2])

        assertThatThrownBy { scenario.submit(team, eleventh.setupId, team.adminIds[2]) }
            .isInstanceOf(BillingCardRateLimitedException::class.java)
        assertThat(pg.issueRequests.get()).isEqualTo(10)
        assertThat(requireNotNull(setups.findById(eleventh.setupId)).status).isEqualTo(SetupStatus.CREATED)
    }

    @Test
    fun `진행 중 제출로 PG 에 가지 않은 동시 제출은 세지 않는다`() {
        val team = scenario.team()
        val held = scenario.create(team)
        pg.nextIssue(Issue.HOLD)
        val first = CompletableFuture.supplyAsync { scenario.submit(team, held.setupId) }
        pg.awaitHeld()
        repeat(5) { assertThat(scenario.submit(team, held.setupId).setupStatus).isEqualTo(SetupStatus.ISSUING) }
        pg.release()
        first.get(10, TimeUnit.SECONDS)

        assertThat(pg.issueRequests.get()).isEqualTo(1)
    }

    private fun rejectedSubmits(team: BillingScenario.Team, userId: String, times: Int) = repeat(times) {
        pg.nextIssue(Issue.REJECT)
        val setupId = scenario.create(team, userId).setupId
        assertThat(scenario.submit(team, setupId, userId).setupStatus).isEqualTo(SetupStatus.ISSUE_REJECTED)
    }

    @Test
    fun `카드 교체 등록이 발급되면 수단만 바뀌고 청구·갱신 재개는 없다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val before = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))
        val canceled = cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        val chargesBefore = pg.chargeRequests.get()

        replaced(team, team.adminIds[1])

        val after = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))
        assertThat(after.id).isNotEqualTo(before.id)
        assertThat(after.methodVersion).isEqualTo(before.methodVersion + 1)
        assertThat(after.payerUserId).isEqualTo(team.adminIds[1])
        assertThat(requireNotNull(methods.findById(requireNotNull(before.id))).status).isEqualTo(MethodStatus.RETIRED)
        assertThat(pg.chargeRequests.get()).isEqualTo(chargesBefore)
        assertThat(count("billing_cycles")).isEqualTo(1)
        val current = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(current.cancelAtPeriodEnd).isEqualTo(canceled.cancelAtPeriodEnd).isTrue()
    }

    @Test
    fun `카드 교체 발급이 거절되거나 등록을 취소하면 기존 카드를 그대로 쓴다`() {
        val team = scenario.team()
        val root = purchased(team)
        val before = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))

        pg.nextIssue(Issue.REJECT)
        val rejected = replaced(team, team.adminId)
        assertThat(requireNotNull(setups.findById(rejected)).status).isEqualTo(SetupStatus.ISSUE_REJECTED)
        val created = scenario.create(team, purpose = SetupPurpose.REPLACE)
        cancelBillingSetupService(CancelBillingSetupCommand(team.workspaceId, team.adminId, created.setupId))

        assertThat(requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id))).id).isEqualTo(before.id)
    }

    @Test
    fun `갱신 거절 뒤 미납 유예가 끝난 구독에는 카드 교체 등록을 열지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(Charge.DECLINE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val pastDue = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ENDED)

        assertThatThrownBy { scenario.create(team, purpose = SetupPurpose.REPLACE) }
            .isInstanceOf(BillingStateChangedException::class.java)
    }

    /**
     * codex 4회차 4번. 카드 교체 발급이 늦는 사이 갱신 tick 이 옛 카드로 PENDING 시도를 열고, 그 뒤 발급 결과로 옛 카드가 RETIRED 가 됐다.
     * 아직 한 번도 안 보낸 시도이므로 지금 ACTIVE 수단(새 결제자)으로 다시 묶어 보낸다.
     */
    @Test
    fun `갱신 시도를 연 뒤 다른 ADMIN 의 카드 교체가 끝나면 첫 청구는 새 카드로 나간다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val old = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))
        val end = requireNotNull(root.currentPeriod).end
        val created = scenario.create(team, team.adminIds[1], purpose = SetupPurpose.REPLACE)
        pg.nextIssue(Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(team, created.setupId, team.adminIds[1]) }
        pg.awaitHeld()
        runBillingRenewalTickService(end)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        val pending = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        assertThat(pending.paymentMethodId).isEqualTo(old.id)
        pg.release()
        submitted.get(10, TimeUnit.SECONDS)

        runBillingTickService(end + Duration.ofSeconds(1))

        val replacedMethod = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))
        assertThat(replacedMethod.id).isNotEqualTo(old.id)
        assertThat(replacedMethod.payerUserId).isEqualTo(team.adminIds[1])
        val charged = requireNotNull(attempts.findById(requireNotNull(pending.id)))
        assertThat(charged.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(charged.paymentMethodId).isEqualTo(replacedMethod.id)
        assertThat(charged.methodVersion).isEqualTo(replacedMethod.methodVersion)
        assertThat(pg.sentCharges.last().billingKey.reveal()).isNotEqualTo(pg.sentCharges.first().billingKey.reveal())
    }

    @Test
    fun `한 번도 안 보낸 갱신 시도의 수단이 사라졌으면 보내지 않고 확정 거절처럼 미납 유예로 둔다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        jdbcTemplate.update("UPDATE billing_payment_methods SET status = 'RETIRED' WHERE subscription_id = ?", root.id)

        runBillingTickService(end + Duration.ofSeconds(1))

        val failed = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        assertThat(failed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(failed.errorCode).isEqualTo(ChargeAttemptHandler.NO_ACTIVE_METHOD)
        assertThat(failed.firstDispatchedAt).isNull()
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.OPEN)
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(
            productEvents.events.filter {
                it.workspaceId == team.workspaceId && it.name == ProductEventName.BILLING_PAYMENT_DECLINED
            }.map { it.userId to it.properties },
        ).containsExactly(team.adminId to mapOf("kind" to "renewal", "reason" to "no_method"))
    }

    /**
     * codex 4회차 5번. 해지 예약 중에 보낸 카드 교체 발급이 늦는 사이 기간이 끝나 root 가 ENDED 가 됐다. 늦게 온 발급은 새 수단을 ACTIVE 로
     * 두지 않고 같은 TX 에서 삭제 의도를 남겨 삭제 worker 가 지운다.
     */
    @Test
    fun `발급이 늦는 사이 구독이 끝나면 교체 카드를 쓰지 않고 빌링키를 지운다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        val created = scenario.create(team, purpose = SetupPurpose.REPLACE)
        pg.nextIssue(Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(team, created.setupId) }
        pg.awaitHeld()
        runBillingRenewalTickService(end)
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ENDED)
        pg.release()
        submitted.get(10, TimeUnit.SECONDS)

        recoverBillingTickService(end + Duration.ofMinutes(5))

        assertLateKeyDeleted(requireNotNull(root.id), created.setupId)
    }

    @Test
    fun `발급이 늦는 사이 공간을 지우면 수단을 쓰지 않고 첫 승인도 만들지 않으며 빌링키를 지운다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        pg.nextIssue(Issue.HOLD)
        val submitted = CompletableFuture.supplyAsync { scenario.submit(team, created.setupId) }
        pg.awaitHeld()
        deleteWorkspaceService(team.adminId, team.workspaceId, team.name)
        pg.release()
        submitted.handle { _, _ -> }.get(10, TimeUnit.SECONDS)

        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))

        val subscriptionId = requireNotNull(requireNotNull(setups.findById(created.setupId)).subscriptionId)
        assertLateKeyDeleted(subscriptionId, created.setupId)
        assertThat(count("billing_payment_attempts")).isZero()
    }

    @Test
    fun `발급 거절로 시도 없이 남은 OPEN cycle 의 상품 조건이 새 등록과 다르면 그 cycle 을 닫고 새 조건으로 새 cycle 을 연다`() {
        val team = scenario.team()
        val old = issueRejectedCycle(team)
        olderPrice(old)

        val setupId = scenario.completed(team)

        assertThat(requireNotNull(cycles.findById(old)).status).isEqualTo(CycleStatus.ABANDONED)
        val reopened = requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)
        assertThat(reopened).isNotEqualTo(old)
        assertThat(requireNotNull(cycles.findById(reopened)).amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)

        runBillingTickService()

        assertThat(attempts.findAllByCycleId(reopened).single().status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.sentCharges.last().amountKrw).isEqualTo(BillingFixtures.PLAN.amountKrw)
    }

    @Test
    fun `조건이 다른 OPEN cycle 에 확정 실패가 아닌 시도가 있으면 닫지 않고 상태 변경으로 거절하고 발급을 보내지 않는다`() {
        val team = scenario.team()
        val old = declinedCycle(team)
        olderPrice(old)
        // 정상 경로로는 생기지 않는 모양(OPEN cycle 의 승인)을 만들어 닫기 전 검사를 본다. 확정 거절은 cycle 을 닫으므로 다시 연다
        jdbcTemplate.update("UPDATE billing_cycles SET status = 'OPEN' WHERE id = ?", old)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET status = 'SUCCEEDED', payment_key = 'pay-x', approved_at = now(), " +
                "completed_at = now() WHERE cycle_id = ?",
            old,
        )
        val created = scenario.create(team)
        val issuesBefore = pg.issueRequests.get()

        assertThatThrownBy {
            scenario.submit(team, created.setupId)
        }.isInstanceOf(BillingStateChangedException::class.java)
        assertThat(requireNotNull(cycles.findById(old)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(requireNotNull(setups.findById(created.setupId)).status).isEqualTo(SetupStatus.CREATED)
        assertThat(pg.issueRequests.get()).isEqualTo(issuesBefore)
        assertThat(rejections(team)).containsExactly(
            team.adminId to mapOf("purpose" to "purchase", "reason" to "state_changed"),
        )
    }

    private fun rejections(team: BillingScenario.Team) = productEvents.events
        .filter { it.workspaceId == team.workspaceId && it.name == ProductEventName.BILLING_CARD_REJECTED }
        .map { it.userId to it.properties }

    private fun assertLateKeyDeleted(subscriptionId: String, setupId: String) {
        val setup = requireNotNull(setups.findById(setupId))
        assertThat(setup.status).isEqualTo(SetupStatus.ISSUED)
        assertThat(methods.findActiveBySubscriptionId(subscriptionId)).isNull()
        val late = requireNotNull(methods.findById(requireNotNull(setup.issuedMethodId)))
        assertThat(late.status).isNotEqualTo(MethodStatus.ACTIVE)
        assertThat(late.keyDeletionRequestedAt).isNotNull()
        assertThat(late.billingKeyCiphertext).isNull()
        assertThat(methods.findAllBySubscriptionId(subscriptionId).map { it.billingKeyCiphertext }).containsOnlyNulls()
    }

    private fun purchased(team: BillingScenario.Team): Subscription {
        scenario.completed(team)
        runBillingTickService()
        return requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
    }

    /** 카드 교체 등록 → 카드 제출. 등록 id 를 돌려준다. */
    private fun replaced(team: BillingScenario.Team, userId: String): String {
        val created = scenario.create(team, userId, purpose = SetupPurpose.REPLACE)
        scenario.submit(team, created.setupId, userId)
        return created.setupId
    }

    /** 카드 발급이 확정 거절돼 구매 cycle 이 시도 없이 OPEN 으로 남은 상태. 새 등록이 이 cycle 을 이어 쓰거나(같은 조건) 닫는다. */
    private fun issueRejectedCycle(team: BillingScenario.Team): String {
        pg.nextIssue(Issue.REJECT)
        val setupId = scenario.completed(team)
        val cycleId = requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)
        assertThat(requireNotNull(cycles.findById(cycleId)).status).isEqualTo(CycleStatus.OPEN)
        assertThat(attempts.findAllByCycleId(cycleId)).isEmpty()
        return cycleId
    }

    private fun declinedCycle(team: BillingScenario.Team): String {
        pg.nextCharge(Charge.DECLINE)
        val setupId = scenario.completed(team)
        runBillingTickService()
        val cycleId = requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)
        assertThat(attempts.findAllByCycleId(cycleId).single().status).isEqualTo(AttemptStatus.FAILED)
        return cycleId
    }

    /** 상품표가 바뀌기 전(옛 가격)에 연 cycle 로 만든다. */
    private fun olderPrice(cycleId: String) {
        jdbcTemplate.update(
            "UPDATE billing_cycles SET amount_krw = 5000, " +
                "plan_snapshot = jsonb_set(plan_snapshot, '{amountKrw}', '5000') WHERE id = ?",
            cycleId,
        )
        assertThat(requireNotNull(cycles.findById(cycleId)).amountKrw).isEqualTo(5_000)
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
