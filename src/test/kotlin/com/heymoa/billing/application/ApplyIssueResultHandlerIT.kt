package com.heymoa.billing.application

import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.workspace.application.DeleteWorkspaceService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class ApplyIssueResultHandlerIT(
    private val applyIssueResultHandler: ApplyIssueResultHandler,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val cancelBillingSetupService: CancelBillingSetupService,
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val cycles: CycleRepository,
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `root 잠금을 기다리기 전에 등록을 읽은 발급 불명 반영은 먼저 커밋된 발급을 ISSUE_UNKNOWN 으로 되돌리지 않는다`() {
        val team = scenario.team()
        val setupId = scenario.completed(team)
        val setup = requireNotNull(setups.findById(setupId))
        assertThat(setup.status).isEqualTo(SetupStatus.ISSUING)

        val late = transactionTemplate.execute {
            jdbcTemplate.queryForList(
                "SELECT id FROM billing_subscriptions WHERE id = ? FOR UPDATE",
                setup.subscriptionId,
            )
            val unknown = CompletableFuture.runAsync {
                applyIssueResultHandler.apply(
                    setupId,
                    setup.claimGeneration,
                    SecretText("bk-race"),
                    RegistrationLookupResult.Unknown(ProviderUnknownReason.TIMEOUT),
                    Instant.now(),
                )
            }
            awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
            applyIssueResultHandler.apply(
                setupId,
                setup.claimGeneration,
                SecretText("bk-race"),
                RegistrationLookupResult.Verified(SecretText("bk-race"), MaskedCard("시험카드", "4330****1234", "CREDIT")),
                Instant.now(),
            )
            unknown
        }
        requireNotNull(late).get(10, TimeUnit.SECONDS)

        assertThat(requireNotNull(setups.findById(setupId)).status).isEqualTo(SetupStatus.ISSUED)
        val prepared = attempts.findAllByCycleId(
            requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId),
        )
        assertThat(prepared.map { it.status }).containsExactly(AttemptStatus.PENDING)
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

        pg.nextIssue(ScriptedBillingProvider.Issue.REJECT)
        val rejected = replaced(team, team.adminId)
        assertThat(requireNotNull(setups.findById(rejected)).status).isEqualTo(SetupStatus.ISSUE_REJECTED)
        val created = scenario.create(team, purpose = SetupPurpose.REPLACE)
        cancelBillingSetupService(CancelBillingSetupCommand(team.workspaceId, team.adminId, created.setupId))

        assertThat(requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id))).id).isEqualTo(before.id)
    }

    @Test
    fun `갱신 거절로 끝난 구독에는 카드 교체 등록을 열지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ENDED)

        assertThatThrownBy { scenario.create(team, purpose = SetupPurpose.REPLACE) }
            .isInstanceOf(BillingStateChangedException::class.java)
    }

    /**
     * codex 4회차 4번. 카드 교체 발급이 늦는 사이 갱신 tick 이 옛 카드로 PENDING 시도를 열고, 그 뒤 발급이 끝나 옛 카드가 RETIRED 가 됐다.
     * 아직 한 번도 안 보낸 시도이므로 지금 ACTIVE 수단(새 결제자)으로 다시 묶어 보낸다.
     */
    @Test
    fun `갱신 시도를 연 뒤 다른 ADMIN 의 카드 교체가 끝나면 첫 청구는 새 카드로 나간다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val old = requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))
        val end = requireNotNull(root.currentPeriod).end
        val created = scenario.create(team, team.adminIds[1], purpose = SetupPurpose.REPLACE)
        scenario.authorize(created)
        completeBillingSetupService(CompleteBillingSetupCommand(team.workspaceId, team.adminIds[1], created.setupId))
        runBillingRenewalTickService(end)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))
        val pending = attempts.findAllByCycleId(requireNotNull(renewal.id)).single()
        assertThat(pending.paymentMethodId).isEqualTo(old.id)

        // 같은 tick 이 발급(옛 카드 RETIRED)을 먼저, 승인을 다음에 한다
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
    fun `한 번도 안 보낸 갱신 시도의 수단이 사라졌으면 보내지 않고 확정 거절처럼 미납 종료한다`() {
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
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.ABANDONED)
        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
    }

    /**
     * codex 4회차 5번. 해지 예약 중에 보낸 카드 교체 발급의 응답을 잃고, 그 사이 기간이 끝나 root 가 ENDED 가 됐다. 늦게 확인된 발급은 새 수단을
     * ACTIVE 로 두지 않고 같은 TX 에서 삭제 의도를 남겨 삭제 worker 가 지운다.
     */
    @Test
    fun `구독이 끝난 뒤 확인된 카드 교체 발급은 새 수단을 쓰지 않고 빌링키를 지운다`() {
        val team = scenario.team()
        val root = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        pg.nextIssue(ScriptedBillingProvider.Issue.UNKNOWN)
        val setupId = replaced(team, team.adminId)
        runBillingRenewalTickService(end)
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ENDED)

        recoverBillingTickService(end + Duration.ofMinutes(5))

        assertLateKeyDeleted(requireNotNull(root.id), setupId)
    }

    @Test
    fun `공간을 지운 뒤 확인된 구매 발급은 수단을 쓰지 않고 첫 승인도 만들지 않으며 빌링키를 지운다`() {
        val team = scenario.team()
        pg.nextIssue(ScriptedBillingProvider.Issue.UNKNOWN)
        val setupId = scenario.completed(team)
        runBillingTickService()
        deleteWorkspaceService(team.adminId, team.workspaceId, team.name)

        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))

        val subscriptionId = requireNotNull(requireNotNull(setups.findById(setupId)).subscriptionId)
        assertLateKeyDeleted(subscriptionId, setupId)
        assertThat(count("billing_payment_attempts")).isZero()
    }

    @Test
    fun `브라우저가 가져온 키가 PG 조회와 다르거나 PG 에 없으면 등록을 확정하지 않는다`() {
        pg.nextIssue(ScriptedBillingProvider.Issue.MISMATCH)
        val mismatched = scenario.completed(scenario.team())
        runBillingTickService()
        pg.nextIssue(ScriptedBillingProvider.Issue.NOT_FOUND)
        val missing = scenario.completed(scenario.team())
        runBillingTickService()

        assertThat(
            listOf(mismatched, missing).map { requireNotNull(setups.findById(it)) }.map {
                it.status to
                    it.failureCode
            },
        )
            .containsExactly(
                SetupStatus.ISSUE_REJECTED to ApplyIssueResultHandler.REGISTRATION_MISMATCH,
                SetupStatus.ISSUE_REJECTED to ApplyIssueResultHandler.REGISTRATION_NOT_FOUND,
            )
        assertThat(count("billing_payment_methods")).isZero()
        assertThat(count("billing_payment_attempts")).isZero()
        assertThat(pg.chargeRequests.get()).isZero()
    }

    @Test
    fun `확인 결과를 모르면 다시 확인해 확정하고 수단과 첫 승인 시도는 하나다`() {
        val key = "bk-recheck-" + UUID.randomUUID()
        pg.nextIssue(ScriptedBillingProvider.Issue.UNKNOWN)
        val setupId = scenario.completed(scenario.team(), billingKey = key)
        runBillingTickService()
        assertThat(requireNotNull(setups.findById(setupId)).status).isEqualTo(SetupStatus.ISSUE_UNKNOWN)

        val later = Instant.now() + Duration.ofMinutes(5)
        recoverBillingTickService(later)
        runBillingTickService(later)
        recoverBillingTickService(later + Duration.ofMinutes(15))
        runBillingTickService(later + Duration.ofMinutes(15))

        assertThat(requireNotNull(setups.findById(setupId)).status).isEqualTo(SetupStatus.ISSUED)
        assertThat(pg.sentVerifies.map { it.billingKey.reveal() }).containsExactly(key, key)
        assertThat(count("billing_payment_methods")).isEqualTo(1)
        assertThat(attempts.findAllByCycleId(requireNotNull(requireNotNull(setups.findById(setupId)).purchaseCycleId)))
            .singleElement().extracting { it.status }.isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(pg.approvals).hasSize(1)
    }

    @Test
    fun `확인을 복구 한도까지 모르면 수동 확인으로 닫고 수단을 만들지 않는다`() {
        repeat(25) { pg.nextIssue(ScriptedBillingProvider.Issue.UNKNOWN) }
        val setupId = scenario.completed(scenario.team())
        runBillingTickService()

        // 결과 불명 뒤 다시 보기까지는 최대 10분(recheckAfter 상한)이다
        (1..25).forEach { recoverBillingTickService(Instant.now() + Duration.ofMinutes(15L * it)) }

        assertThat(requireNotNull(setups.findById(setupId)).status).isEqualTo(SetupStatus.ISSUE_UNRECOVERABLE)
        assertThat(pg.issueRequests.get()).isEqualTo(20)
        assertThat(count("billing_payment_methods")).isZero()
    }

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

    /** 카드 교체 등록 → 인증 → complete → 발급 tick. 등록 id 를 돌려준다. */
    private fun replaced(team: BillingScenario.Team, userId: String): String {
        val created = scenario.create(team, userId, purpose = SetupPurpose.REPLACE)
        scenario.authorize(created)
        completeBillingSetupService(CompleteBillingSetupCommand(team.workspaceId, userId, created.setupId))
        runBillingTickService()
        return created.setupId
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
