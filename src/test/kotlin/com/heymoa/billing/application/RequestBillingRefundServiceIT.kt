package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.RequestBillingRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingRefundNotAllowedException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Cancel
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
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

/** 사용자 전액 환불(APP-1559). 환불 worker 는 보상 환불과 같은 것(origin=USER)을 쓴다. */
class RequestBillingRefundServiceIT(
    private val requestBillingRefundService: RequestBillingRefundService,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val recordingUsagePort: RecordingUsagePort,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val startTranscription: StartTranscriptionSessionService,
    private val lifecycle: TranscriptionSessionLifecycleHandler,
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `결제 뒤 조건 안이면 전액 환불하고 cycle REFUNDED·지급 REVOKED·구독 ENDED 가 된다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)

        val requested = requestBillingRefundService(command(team, root, paid, "refund-1"))
        runBillingTickService()

        val refund = requireNotNull(refunds.findById(requested.refundId))
        assertThat(refund.origin).isEqualTo(RefundOrigin.USER)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.amountKrw).isEqualTo(paid.amountKrw)
        assertThat(pg.sentCancels.single().amountKrw).isEqualTo(paid.amountKrw)
        assertThat(requireNotNull(cycles.findById(paid.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(paid.id))?.status).isEqualTo(GrantStatus.REVOKED)
        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
    }

    @Test
    fun `같은 요청 키 재전송은 같은 환불을 돌려주고 취소 효과는 하나다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        val command = command(team, root, paid, "refund-1")

        val first = requestBillingRefundService(command)
        val second = requestBillingRefundService(command)
        runBillingTickService()

        assertThat(second.refundId).isEqualTo(first.refundId)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(pg.cancels).hasSize(1)
    }

    @Test
    fun `최신 청구·금액·버전이 화면이 본 것과 다르면 BILLING_STATE_CHANGED 다`() {
        val team = scenario.team()
        val (root, purchase) = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewed = requireNotNull(subscriptions.findById(requireNotNull(root.id)))

        // 갱신 뒤에는 첫 구매가 최신 청구가 아니다
        assertThatThrownBy { requestBillingRefundService(command(team, renewed, purchase, "refund-1")) }
            .isInstanceOf(BillingStateChangedException::class.java)
        val latest = attempts.findAllByCycleId(requireNotNull(renewed.currentPaidCycleId)).single()
        assertThatThrownBy {
            requestBillingRefundService(command(team, renewed, latest, "refund-2").copy(amountKrw = 1))
        }.isInstanceOf(BillingStateChangedException::class.java)
        assertThatThrownBy { requestBillingRefundService(command(team, root, latest, "refund-3")) }
            .isInstanceOf(BillingStateChangedException::class.java)
        assertThat(count("billing_refunds")).isZero()
    }

    @Test
    fun `결제 뒤 환불 기간이 지났거나 그 기간에 많이 썼으면 전용 오류로 거절한다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET completed_at = now() - interval '8 days' WHERE id = ?",
            paid.id,
        )
        assertThatThrownBy { requestBillingRefundService(command(team, root, paid, "refund-1")) }
            .isInstanceOf(BillingRefundNotAllowedException::class.java)

        val other = scenario.team()
        val (otherRoot, otherPaid) = purchased(other)
        val target = requireNotNull(recordingUsagePort.prepare(other.workspaceId, Instant.now()))
        jdbcTemplate.update(
            "UPDATE billing_usage_periods SET used_samples = ? WHERE id = ?",
            61L * 60 * 16_000,
            target.usagePeriodId,
        )
        assertThatThrownBy { requestBillingRefundService(command(other, otherRoot, otherPaid, "refund-2")) }
            .isInstanceOf(BillingRefundNotAllowedException::class.java)
        assertThat(count("billing_refunds")).isZero()
    }

    /**
     * codex 4회차 2번. 봉인 전 녹음은 사용량 합에 아직 없어, 사용량 합만 보면 녹음 중에 전액 환불을 받는다. 실제 녹음 시작 경로로 세션을
     * 열어 두면(녹음 본체의 세션이 READY·ACTIVE) 거절하고 화면도 환불을 보이지 않으며, 세션이 닫히면 다시 받는다.
     */
    @Test
    fun `녹음 중인 세션이 있으면 환불을 거절하고 세션이 닫히면 받는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { enforced.enforce(it.workspaceId) }
        val team = BillingScenario.Team(f.workspaceId, f.workspace.name, listOf(f.userId), f.userId)
        val (root, paid) = purchased(team)
        val sessionId = startTranscription(StartTranscriptionSessionCommand(f.userId, requireNotNull(f.note.id)))
            .session.sessionId

        assertThatThrownBy { requestBillingRefundService(command(team, root, paid, "refund-1")) }
            .isInstanceOf(BillingRefundNotAllowedException::class.java)
        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions)
            .doesNotContain(BillingAction.REQUEST_REFUND)
        assertThat(count("billing_refunds")).isZero()

        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        assertThat(getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions)
            .contains(BillingAction.REQUEST_REFUND)
        requestBillingRefundService(command(team, root, paid, "refund-2"))
        assertThat(count("billing_refunds")).isEqualTo(1)
    }

    /**
     * codex 4회차 7번. 갱신이 확정 거절돼 PAST_DUE 인 동안 지금 유료 cycle(이전 결제)을 환불하면 구독은 끝난다. 그 TX 에서 미납 갱신 cycle 을
     * ABANDONED 로 닫고 그 cycle 의 GRACE 지급도 거둔다 — 남기면 ENDED 인데 OPEN cycle 과 무제한 유예 권한이 남는다. 결과 불명 갱신 시도가
     * 있으면 요청 단계에서 BILLING_IN_PROGRESS 로 막힌다.
     */
    @Test
    fun `미납 중 이전 결제를 환불하면 구독을 끝내며 미납 갱신 cycle 을 닫고 유예 지급을 거둔다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        // 갱신 시도가 아직 정해지지 않았다(PENDING — 결과 불명과 같은 미정산)
        val opened = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThatThrownBy { requestBillingRefundService(command(team, opened, paid, "refund-1")) }
            .isInstanceOf(BillingInProgressException::class.java)

        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingTickService(end + Duration.ofSeconds(1))
        val pastDue = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        val renewal = requireNotNull(cycles.findOpenBySubscriptionId(requireNotNull(root.id)))

        requestBillingRefundService(command(team, pastDue, paid, "refund-2"))
        runBillingTickService(end + Duration.ofMinutes(6))

        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
        assertThat(requireNotNull(cycles.findById(requireNotNull(renewal.id))).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(
            grants.findBySource(
                requireNotNull(root.id),
                GrantSourceKind.GRACE,
                EntitlementGrant.graceSourceKey(requireNotNull(renewal.id)),
            )?.status,
        ).isEqualTo(GrantStatus.REVOKED)
    }

    /**
     * codex 4회차 9번. 위 시험은 늦은 응답이 「이미 반영된 같은 사실」로 무효과라 current paid cycle 비교에 닿지 않는다. 여기서는 아직 반영되지
     * 않은 원 환불(이전 결제 대상)의 취소 완료가 current paid cycle 이 바뀐 뒤에 처음 도착한다 — 요청 가드는 이 상태를 만들지 않으므로 환불
     * 행을 도메인 팩토리로 남기고 실제 환불 worker 로 보낸다. 원 cycle·지급은 정리하되 지금 구독은 끝내지 않는다.
     */
    @Test
    fun `지금 유료 cycle 이 바뀐 뒤 처음 도착한 이전 결제의 환불 결과는 지금 구독을 끝내지 않는다`() {
        val team = scenario.team()
        val (root, purchase) = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewed = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(renewed.currentPaidCycleId).isNotEqualTo(purchase.cycleId)
        val current = attempts.findAllByCycleId(requireNotNull(renewed.currentPaidCycleId)).single()
        refunds.save(
            Refund.user(purchase, team.adminId, "late-original-refund", pg.requestContractVersion, Instant.now()),
        )

        runBillingTickService(end + Duration.ofSeconds(2))

        assertThat(pg.sentCancels.single().paymentKey).isEqualTo(purchase.paymentKey)
        assertThat(requireNotNull(cycles.findById(purchase.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(purchase.id))?.status)
            .isEqualTo(GrantStatus.REVOKED)
        val after = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(after.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(after.currentPaidCycleId).isEqualTo(renewed.currentPaidCycleId)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(current.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
    }

    @Test
    fun `환불 결과가 늦게 와도 그 사이 새로 시작한 구독을 끝내지 않는다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        pg.nextCancel(Cancel.HOLD)
        requestBillingRefundService(command(team, root, paid, "refund-1"))
        val first = CompletableFuture.supplyAsync { runBillingTickService() }
        pg.awaitCancelHeld()
        // 첫 작업자가 PG 응답을 붙든 사이 리스가 지나 복구 조회가 환불을 확정한다
        recoverBillingTickService(Instant.now() + Duration.ofMinutes(3))
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ENDED)
        // 새로 구독한다
        scenario.completed(team)
        runBillingTickService(Instant.now() + Duration.ofMinutes(4))
        val resubscribed = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(resubscribed.status).isEqualTo(SubscriptionStatus.ACTIVE)

        pg.releaseCancel()
        first.get(20, TimeUnit.SECONDS)

        val after = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(after.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(after.currentPaidCycleId).isEqualTo(resubscribed.currentPaidCycleId)
        val current = attempts.findAllByCycleId(requireNotNull(after.currentPaidCycleId)).single()
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(current.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(pg.cancels).hasSize(1)
    }

    private fun purchased(team: BillingScenario.Team): Pair<Subscription, PaymentAttempt> {
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        return root to attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()
    }

    private fun command(team: BillingScenario.Team, root: Subscription, paid: PaymentAttempt, requestKey: String) =
        RequestBillingRefundCommand(
            workspaceId = team.workspaceId,
            userId = team.adminId,
            requestKey = requestKey,
            paymentAttemptId = requireNotNull(paid.id),
            amountKrw = paid.amountKrw,
            expectedVersion = root.version,
        )

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
