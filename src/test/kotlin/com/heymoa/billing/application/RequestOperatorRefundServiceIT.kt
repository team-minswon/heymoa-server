package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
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
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Cancel
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.exception.NotOperatorException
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

/**
 * 운영자 전액 환불(2026-11-11 「환불은 문의로만」). 사용자 명령이던 입구를 운영자 명령으로 바꿨고, 환불 worker 는 보상 환불과 같은 것
 * (origin=OPERATOR)을 쓴다. 아래 늦은 결과·경합 시험은 사용자 명령 시절의 것을 준비 단계만 바꿔 그대로 둔다.
 */
class RequestOperatorRefundServiceIT(
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
    private val operators: Operators,
) : AbstractIntegrationTest() {
    private lateinit var operatorId: String

    @BeforeEach
    fun reset() {
        pg.reset()
        // 운영자는 고객 공간의 멤버가 아니다
        operatorId = requireNotNull(fixtures.user().id).also(operators::allow)
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `운영자가 사유와 함께 요청하면 전액 환불하고 cycle REFUNDED·지급 REVOKED·구독 ENDED 가 된다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)

        val requested = requestOperatorRefundService(command(paid, "refund-1"))
        // 의도를 기록하는 즉시 다음 갱신이 멈춘다
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).cancelAtPeriodEnd).isTrue()
        runBillingTickService()

        val refund = requireNotNull(refunds.findById(requested.refundId))
        assertThat(refund.origin).isEqualTo(RefundOrigin.OPERATOR)
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(refund.requestedByUserId).isEqualTo(operatorId)
        assertThat(refund.reasonNote).isEqualTo(REASON)
        assertThat(refund.amountKrw).isEqualTo(paid.amountKrw)
        assertThat(pg.sentCancels.single().amountKrw).isEqualTo(paid.amountKrw)
        assertThat(requireNotNull(cycles.findById(paid.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(paid.id))?.status).isEqualTo(GrantStatus.REVOKED)
        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
        // 종료 알림은 갱신 거절로 끝날 때만이다(APP-1560)
        assertThat(count("notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID'")).isZero()
    }

    /**
     * 환불 접수는 감사 한 줄을 같은 TX 에 남긴다. 그 줄을 쓰지 못하면(같은 키의 다른 운영 기록) 환불 의도·갱신 중단도 남지 않는다
     * (V03 G10).
     */
    @Test
    fun `환불을 접수하면 감사 기록 한 줄이 같은 트랜잭션에 남는다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        jdbcTemplate.update(
            "INSERT INTO billing_operator_actions (id, operator_user_id, action, target_kind, target_id, reason, " +
                "request_key, created_at) VALUES ('0AUDITCLASH01', ?, 'ACKNOWLEDGE', 'KEY_DELETION', " +
                "'0000000000000', '앞 기록', 'refund-taken', now())",
            operatorId,
        )

        assertThatThrownBy { requestOperatorRefundService(command(paid, "refund-taken")) }
            .isInstanceOf(BillingRequestKeyConflictException::class.java)
        assertThat(count("billing_refunds")).isZero()
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).cancelAtPeriodEnd).isFalse()

        requestOperatorRefundService(command(paid, "refund-1"))

        val audit = jdbcTemplate.queryForList(
            "SELECT * FROM billing_operator_actions WHERE request_key = 'refund-1'",
        ).single()
        assertThat(audit["operator_user_id"]).isEqualTo(operatorId)
        assertThat(audit["action"]).isEqualTo("REQUEST_REFUND")
        assertThat(audit["target_kind"]).isEqualTo("ATTEMPT")
        assertThat(audit["target_id"]).isEqualTo(paid.id)
        assertThat(audit["workspace_id"]).isEqualTo(team.workspaceId)
        assertThat(audit["reason"]).isEqualTo(REASON)
    }

    @Test
    fun `운영자 목록에 없으면 결제가 없을 때와 같이 거절하고 아무것도 남기지 않는다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)

        // 그 공간의 ADMIN 이어도 운영자가 아니면 못 부른다
        assertThatThrownBy {
            requestOperatorRefundService(command(paid, "refund-1").copy(operatorUserId = team.adminId))
        }
            .isInstanceOf(NotOperatorException::class.java)
        assertThatThrownBy {
            requestOperatorRefundService(command(paid, "refund-2").copy(paymentAttemptId = "0000000000000"))
        }
            .isInstanceOf(BillingPaymentNotFoundException::class.java)
        assertThat(count("billing_refunds")).isZero()
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).cancelAtPeriodEnd).isFalse()
    }

    @Test
    fun `같은 요청 키 재전송은 같은 환불을 돌려주고 다른 본문이면 충돌이며 취소 효과는 하나다`() {
        val team = scenario.team()
        val (_, paid) = purchased(team)
        val command = command(paid, "refund-1")

        val first = requestOperatorRefundService(command)
        val second = requestOperatorRefundService(command)
        assertThatThrownBy { requestOperatorRefundService(command.copy(reason = "다른 사유")) }
            .isInstanceOf(BillingRequestKeyConflictException::class.java)
        runBillingTickService()

        assertThat(second.refundId).isEqualTo(first.refundId)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(pg.cancels).hasSize(1)
    }

    @Test
    fun `이미 진행 중이거나 끝난 환불이 있으면 새로 만들지 않고 그 상태를 돌려준다`() {
        val team = scenario.team()
        val (_, paid) = purchased(team)
        val first = requestOperatorRefundService(command(paid, "refund-1"))

        val pending = requestOperatorRefundService(command(paid, "refund-2"))
        assertThat(pending.refundId).isEqualTo(first.refundId)
        assertThat(pending.status).isEqualTo(RefundStatus.PENDING)

        runBillingTickService()
        val done = requestOperatorRefundService(command(paid, "refund-3"))
        assertThat(done.refundId).isEqualTo(first.refundId)
        assertThat(done.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(count("billing_refunds")).isEqualTo(1)
        assertThat(pg.cancels).hasSize(1)
    }

    @Test
    fun `승인되지 않았거나 결과를 모르는 결제는 환불하지 않는다`() {
        val team = scenario.team()
        val (_, paid) = purchased(team)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET status = 'UNKNOWN', completed_at = NULL WHERE id = ?",
            paid.id,
        )
        assertThat(requireNotNull(attempts.findById(requireNotNull(paid.id))).status).isEqualTo(AttemptStatus.UNKNOWN)

        assertThatThrownBy { requestOperatorRefundService(command(paid, "refund-1")) }
            .isInstanceOf(BillingStateChangedException::class.java)
        assertThat(count("billing_refunds")).isZero()
    }

    /**
     * 갱신 시도가 정해지기 전에는 이전 결제의 환불을 받지 않는다(BILLING_IN_PROGRESS). 갱신이 확정 거절되면 미납 유예를 거쳐 ENDED/UNPAID 로
     * 끝나고(APP-1623), 그 뒤 이전 결제를 환불하면 그 결제의 지급만 거둔다 — 이미 끝난 구독의 종료 사유는 미납 그대로다.
     */
    @Test
    fun `갱신 거절로 끝난 뒤 이전 결제를 환불하면 지급만 거두고 종료 사유는 미납 그대로다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        // 갱신 시도가 아직 정해지지 않았다(PENDING — 결과 불명과 같은 미정산)
        assertThatThrownBy { requestOperatorRefundService(command(paid, "refund-1")) }
            .isInstanceOf(BillingInProgressException::class.java)

        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingTickService(end + Duration.ofSeconds(1))
        val pastDue = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).closedReason)
            .isEqualTo(SubscriptionClosedReason.UNPAID)

        requestOperatorRefundService(command(paid, "refund-2"))
        runBillingTickService(end + Duration.ofMinutes(6))

        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(paid.id))?.status).isEqualTo(GrantStatus.REVOKED)
        assertThat(cycles.findOpenBySubscriptionId(requireNotNull(root.id))).isNull()
    }

    /**
     * codex 4회차 9번. 위 시험은 늦은 응답이 「이미 반영된 같은 사실」로 무효과라 current paid cycle 비교에 닿지 않는다. 여기서는 아직 반영되지
     * 않은 원 환불(이전 결제 대상)의 취소 완료가 current paid cycle 이 바뀐 뒤에 처음 도착한다 — 환불 행을 도메인 팩토리로 남기고 실제 환불
     * worker 로 보낸다. 원 cycle·지급은 정리하되 지금 구독은 끝내지 않는다.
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
            Refund.operator(purchase, operatorId, REASON, "late-original-refund", Instant.now()),
        )

        runBillingTickService(end + Duration.ofSeconds(2))

        assertThat(pg.sentCancels.single().orderId).isEqualTo(purchase.orderId)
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
    fun `갱신이 성공한 뒤 지난 기간 결제를 환불하면 그 결제의 지급만 거두고 다음 갱신은 멈추지 않는다`() {
        val team = scenario.team()
        val (root, purchase) = purchased(team)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewed = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(renewed.currentPaidCycleId).isNotEqualTo(purchase.cycleId)

        requestOperatorRefundService(command(purchase, "refund-old"))
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).cancelAtPeriodEnd).isFalse()
        runBillingTickService(end + Duration.ofSeconds(2))

        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(purchase.id))?.status)
            .isEqualTo(GrantStatus.REVOKED)
        val after = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(after.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(after.cancelAtPeriodEnd).isFalse()
        assertThat(after.currentPaidCycleId).isEqualTo(renewed.currentPaidCycleId)
    }

    @Test
    fun `환불 결과가 늦게 와도 그 사이 새로 시작한 구독을 끝내지 않는다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        pg.nextCancel(Cancel.HOLD)
        requestOperatorRefundService(command(paid, "refund-1"))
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

    @Test
    fun `지금 기간 결제를 환불한 뒤 기간 끝을 넘겨도 다음 승인을 보내지 않고 빌링키를 지운다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        requestOperatorRefundService(command(paid, "refund-1"))
        runBillingTickService()
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.SUCCEEDED)
        val charges = pg.chargeRequests.get()

        afterPeriodEnd(root)

        assertNoRenewal(charges)
        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
        assertThat(pg.deleteRequests.get()).isEqualTo(1)
        assertThat(count("billing_payment_methods WHERE billing_key_ciphertext IS NULL")).isEqualTo(1)
    }

    @Test
    fun `환불 결과를 모르는 채 기간 끝을 넘겨도 다음 승인을 보내지 않고 빌링키 삭제는 환불이 정해질 때까지 미룬다`() {
        val team = scenario.team()
        val (root, paid) = purchased(team)
        pg.nextCancel(Cancel.LOSE_RESPONSE)
        requestOperatorRefundService(command(paid, "refund-1"))
        runBillingTickService()
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)
        // 복구 조회에도 PG 가 취소를 아직 보여 주지 않는다
        pg.cancelLookupVisible = false
        val charges = pg.chargeRequests.get()

        afterPeriodEnd(root)

        assertNoRenewal(charges)
        assertThat(onlyRefund().status).isEqualTo(RefundStatus.UNKNOWN)
        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        // 삭제 의도는 남지만 금액이 정해지지 않은 거래가 있어 PG 에 보내지 않는다
        assertThat(count("billing_payment_methods WHERE key_deletion_requested_at IS NOT NULL")).isEqualTo(1)
        assertThat(pg.deleteRequests.get()).isZero()
        assertThat(count("billing_payment_methods WHERE billing_key_ciphertext IS NOT NULL")).isEqualTo(1)
    }

    /** 기간 끝을 넘겨 갱신·실행·복구 tick 을 차례로 돌린다. */
    private fun afterPeriodEnd(root: Subscription) {
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end + Duration.ofSeconds(1))
        runBillingTickService(end + Duration.ofMinutes(1))
        recoverBillingTickService(end + Duration.ofMinutes(10))
        runBillingTickService(end + Duration.ofMinutes(11))
    }

    private fun assertNoRenewal(chargesBefore: Int) {
        assertThat(pg.chargeRequests.get()).isEqualTo(chargesBefore)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
        assertThat(count("billing_payment_attempts")).isEqualTo(1)
        assertThat(count("billing_entitlement_grants WHERE source_kind = 'RENEWAL_PENDING'")).isZero()
    }

    private fun onlyRefund(): Refund = requireNotNull(
        refunds.findById(
            requireNotNull(jdbcTemplate.queryForList("SELECT id FROM billing_refunds", String::class.java).single()),
        ),
    )

    private fun purchased(team: BillingScenario.Team): Pair<Subscription, PaymentAttempt> {
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        return root to attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()
    }

    private fun command(paid: PaymentAttempt, requestKey: String) =
        RequestOperatorRefundCommand(operatorId, requireNotNull(paid.id), REASON, requestKey)

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private companion object {
        const val REASON = "문의 #12: 결제 직후 해지 요청"
    }
}
