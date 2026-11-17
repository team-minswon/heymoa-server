package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RefundResolution
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.dto.ResolveRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Cancel
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class ResolveRefundServiceIT(
    private val resolveRefundService: ResolveRefundService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val runBillingTickService: RunBillingTickService,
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
        operatorId = requireNotNull(fixtures.user().id).also(operators::allow)
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `결과 불명 환불을 완료로 확정하면 환불 결과와 같이 반영하고 감사 한 줄을 남긴다`() {
        val paid = purchased(scenario.team())
        pg.nextCancel(Cancel.LOSE_RESPONSE)
        val refundId = refund(paid, "refund-1")
        assertThat(requireNotNull(refunds.findById(refundId)).status).isEqualTo(RefundStatus.UNKNOWN)

        resolveRefundService(command(refundId, RefundResolution.COMPLETED, "resolve-1"))

        val settled = requireNotNull(refunds.findById(refundId))
        assertThat(settled.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(settled.remoteTransactionKey).isEqualTo(PG_KEY)
        assertThat(requireNotNull(cycles.findById(paid.cycleId)).status).isEqualTo(CycleStatus.REFUNDED)
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(paid.id))?.status).isEqualTo(GrantStatus.REVOKED)
        val root = requireNotNull(subscriptions.findById(paid.subscriptionId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(root.closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
        assertThat(actions()).containsExactly("REQUEST_REFUND", "REFUND_COMPLETED")
    }

    @Test
    fun `PG 가 거절한 환불을 완료되지 않음으로 닫으면 같은 승인에 환불을 다시 걸 수 있다`() {
        val paid = purchased(scenario.team())
        pg.nextCancel(Cancel.REJECT)
        val rejected = refund(paid, "refund-1")
        val failed = requireNotNull(refunds.findById(rejected))
        assertThat(failed.status).isEqualTo(RefundStatus.FAILED)
        assertThat(failed.requiresManualReview).isTrue()
        assertThatThrownBy { refund(paid, "refund-2") }.isInstanceOf(BillingInProgressException::class.java)
        assertThatThrownBy { resolveRefundService(command(rejected, RefundResolution.COMPLETED, "resolve-0")) }
            .isInstanceOf(BillingStateChangedException::class.java)

        resolveRefundService(command(rejected, RefundResolution.NOT_COMPLETED, "resolve-1", pgKey = null))
        assertThat(requireNotNull(refunds.findById(rejected)).requiresManualReview).isFalse()

        val ledger = pg.approvals.toMap()
        pg.reset()
        pg.approvals.putAll(ledger)
        val again = refund(paid, "refund-3")
        assertThat(again).isNotEqualTo(rejected)
        assertThat(requireNotNull(refunds.findById(again)).status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(requireNotNull(subscriptions.findById(paid.subscriptionId)).status)
            .isEqualTo(SubscriptionStatus.ENDED)
        assertThat(actions()).containsExactly("REQUEST_REFUND", "REFUND_NOT_COMPLETED", "REQUEST_REFUND")
    }

    private fun purchased(team: BillingScenario.Team): PaymentAttempt {
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        return attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()
    }

    private fun refund(paid: PaymentAttempt, requestKey: String): String {
        val requested = requestOperatorRefundService(
            RequestOperatorRefundCommand(operatorId, requireNotNull(paid.id), REASON, requestKey),
        )
        runBillingTickService()
        return requested.refundId
    }

    private fun command(refundId: String, outcome: RefundResolution, requestKey: String, pgKey: String? = PG_KEY) =
        ResolveRefundCommand(operatorId, refundId, outcome, pgKey, REASON, requestKey)

    private fun actions(): List<String?> = jdbcTemplate.queryForList(
        "SELECT action FROM billing_operator_actions ORDER BY created_at, id",
        String::class.java,
    )

    private companion object {
        const val PG_KEY = "cancel_operator_confirmed"
        const val REASON = "PG 관리 화면에서 취소 확인(문의 #9)"
    }
}
