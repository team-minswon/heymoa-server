package com.heymoa.billing.application

import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.DeleteBillingPaymentMethodCommand
import com.heymoa.billing.application.exception.BillingMethodInUseException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.LeaveWorkspaceService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 빌링키 삭제(APP-1559). 의도 기록 → PG 삭제(TX 밖, 복구 tick) → 암호문 NULL. 거래 기록은 남는다. */
class BillingKeyDeletionHandlerIT(
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val resumeBillingSubscriptionService: ResumeBillingSubscriptionService,
    private val deleteBillingPaymentMethodService: DeleteBillingPaymentMethodService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val subscriptions: SubscriptionRepository,
    private val methods: PaymentMethodRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `해지 예약한 구독이 기간 끝에 닫히면 복구 tick 이 PG 에서 빌링키를 지우고 암호문을 비우며 거래 기록은 남긴다`() {
        val team = scenario.team()
        val root = purchased(team)
        val method = activeMethod(root)
        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        val end = requireNotNull(root.currentPeriod).end

        runBillingRenewalTickService(end)
        recoverBillingTickService(end + Duration.ofSeconds(1))

        val deleted = requireNotNull(methods.findById(requireNotNull(method.id)))
        assertThat(deleted.billingKeyCiphertext).isNull()
        assertThat(deleted.status).isEqualTo(MethodStatus.REVOKED)
        assertThat(pg.deleteRequests.get()).isEqualTo(1)
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
        // 다시 돌아도 보내지 않는다
        recoverBillingTickService(end + Duration.ofMinutes(5))
        assertThat(pg.deleteRequests.get()).isEqualTo(1)
    }

    @Test
    fun `결제자가 나가면 키 삭제를 예약하지만 미정산 승인·환불이 끝날 때까지 PG 삭제를 보내지 않는다`() {
        val team = scenario.team(admins = 2)
        pg.nextCharge(Charge.HOLD)
        scenario.completed(team)
        val tick = CompletableFuture.supplyAsync { runBillingTickService() }
        pg.awaitHeld()
        leaveWorkspaceService(team.workspaceId, team.adminId, team.name)
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val method = requireNotNull(methods.findAllBySubscriptionId(requireNotNull(root.id)).single())
        assertThat(method.keyDeletionRequestedAt).isNotNull()
        assertThat(method.status).isEqualTo(MethodStatus.REVOKED)

        // 승인 결과가 아직 안 왔다. 복구 tick 은 키를 보내지 않는다
        recoverBillingTickService(Instant.now())
        assertThat(pg.deleteRequests.get()).isZero()

        pg.release()
        tick.get(20, TimeUnit.SECONDS)
        assertThat(
            jdbcTemplate.queryForObject("SELECT status FROM billing_refunds", String::class.java),
        ).isEqualTo(RefundStatus.SUCCEEDED.name)
        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))

        assertThat(pg.deleteRequests.get()).isEqualTo(1)
        assertThat(requireNotNull(methods.findById(requireNotNull(method.id))).billingKeyCiphertext).isNull()
    }

    @Test
    fun `PG 삭제 결과를 모르면 암호문을 남기고 다음 tick 에 다시 보낸다`() {
        val team = scenario.team()
        val root = purchased(team)
        val method = activeMethod(root)
        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        deleteBillingPaymentMethodService(
            DeleteBillingPaymentMethodCommand(team.workspaceId, team.adminId, requireNotNull(method.id)),
        )
        pg.deleteUnknown = true

        recoverBillingTickService(Instant.now())
        assertThat(requireNotNull(methods.findById(requireNotNull(method.id))).billingKeyCiphertext).isNotNull()

        pg.deleteUnknown = false
        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))
        assertThat(requireNotNull(methods.findById(requireNotNull(method.id))).billingKeyCiphertext).isNull()
        assertThat(pg.deleteRequests.get()).isEqualTo(2)
    }

    /**
     * codex 4회차 6번. PG 가 삭제 결과를 끝내 알려 주지 않으면(이미 지운 키에 4xx 등) `recovery-claim-limit`(20) 번 보낸 뒤 수동 확인으로
     * 멈추고 더는 자동으로 보내지 않는다. 멈춘 사실은 행에 남는다.
     */
    @Test
    fun `PG 삭제 결과를 한도까지 모르면 수동 확인으로 멈추고 더 보내지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val method = activeMethod(root)
        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        deleteBillingPaymentMethodService(
            DeleteBillingPaymentMethodCommand(team.workspaceId, team.adminId, requireNotNull(method.id)),
        )
        pg.deleteUnknown = true

        // 결과 불명 뒤 다시 보내기까지는 최대 10분(recheckAfter 상한)이다
        (1..25).forEach { recoverBillingTickService(Instant.now() + Duration.ofMinutes(15L * it)) }
        pg.deleteUnknown = false
        recoverBillingTickService(Instant.now() + Duration.ofDays(1))

        assertThat(pg.deleteRequests.get()).isEqualTo(20)
        val halted = requireNotNull(methods.findById(requireNotNull(method.id)))
        assertThat(halted.keyDeletionManualReview).isTrue()
        assertThat(halted.billingKeyCiphertext).isNotNull()
    }

    @Test
    fun `살아 있는 구독의 카드는 지우지 않고, 해지 예약 뒤 지우면 재개할 수 없다`() {
        val team = scenario.team()
        val root = purchased(team)
        val method = activeMethod(root)
        val delete = DeleteBillingPaymentMethodCommand(team.workspaceId, team.adminId, requireNotNull(method.id))

        assertThatThrownBy { deleteBillingPaymentMethodService(delete) }
            .isInstanceOf(BillingMethodInUseException::class.java)

        val canceled = cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "cancel-1", root.version),
        )
        deleteBillingPaymentMethodService(delete)
        deleteBillingPaymentMethodService(delete)

        assertThat(requireNotNull(methods.findById(requireNotNull(method.id))).status).isEqualTo(MethodStatus.REVOKED)
        assertThatThrownBy {
            resumeBillingSubscriptionService(
                ChangeBillingSubscriptionCommand(team.workspaceId, team.adminId, "resume-1", canceled.version),
            )
        }.isInstanceOf(BillingStateChangedException::class.java)
    }

    /** V03 G2. 카드 교체가 성공해 물러난 수단의 키를 지운다(수단마다 자기 키라 새 카드는 다른 키다). */
    @Test
    fun `카드 교체가 끝나면 물러난 카드의 키를 지운다`() {
        val team = scenario.team(admins = 2)
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val original = activeMethod(root)
        val firstKey = pg.issuedKeys.single()

        val created = scenario.create(team, team.adminIds[1], purpose = SetupPurpose.REPLACE)
        scenario.submit(team, created.setupId, team.adminIds[1])
        val retired = requireNotNull(methods.findById(requireNotNull(original.id)))
        assertThat(retired.status).isEqualTo(MethodStatus.RETIRED)
        assertThat(retired.keyDeletionRequestedAt).isNotNull()
        recoverBillingTickService(Instant.now() + Duration.ofMinutes(5))

        assertThat(pg.deletedBillingKeys).containsExactly(firstKey)
        assertThat(requireNotNull(methods.findById(requireNotNull(original.id))).billingKeyCiphertext).isNull()
        assertThat(activeMethod(root).payerUserId).isEqualTo(team.adminIds[1])
        assertThat(activeMethod(root).billingKeyCiphertext).isNotNull()
    }

    private fun purchased(team: BillingScenario.Team): Subscription {
        scenario.completed(team)
        runBillingTickService()
        return requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
    }

    private fun activeMethod(root: Subscription): PaymentMethod =
        requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id)))

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
