package com.heymoa.billing.application

import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.exception.NotOperatorException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant

class ResolveChargeAttemptServiceIT(
    private val resolveChargeAttemptService: ResolveChargeAttemptService,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val watchRepository: BillingWatchRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
    private val operators: Operators,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val refunds: RefundRepository,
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
    fun `수동 확인이 걸린 첫 구매를 승인으로 확정하면 권한을 주고 감사 한 줄을 남기며 그 공간의 명령이 다시 열린다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)
        assertThat(attempts.existsUnsettledBySubscriptionId(attempt.subscriptionId)).isTrue()

        val action = resolveChargeAttemptService(command(attempt, ChargeResolution.APPROVED, "resolve-1"))

        val settled = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.paymentKey).isEqualTo(PG_KEY)
        assertThat(settled.requiresManualReview).isFalse()
        val root = requireNotNull(subscriptions.findById(attempt.subscriptionId))
        assertThat(root.status).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(auditRows()).containsExactly(listOf("ATTEMPT_APPROVED", attempt.id, PG_KEY, team.workspaceId))
        assertThat(action.targetId).isEqualTo(attempt.id)
        assertThat(attempts.existsUnsettledBySubscriptionId(attempt.subscriptionId)).isFalse()
        scenario.create(team, purpose = SetupPurpose.REPLACE)
        assertThat(counts().reviewAttempts).isZero()
        assertThat(pg.sentCharges).hasSize(1)
    }

    @Test
    fun `승인되지 않음으로 확정하면 회차가 닫히고 감사 한 줄을 남기며 새로 구매할 수 있다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)

        resolveChargeAttemptService(command(attempt, ChargeResolution.NOT_APPROVED, "resolve-1", pgKey = null))

        val settled = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(settled.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(requireNotNull(cycles.findById(attempt.cycleId)).status).isEqualTo(CycleStatus.ABANDONED)
        assertThat(auditRows()).containsExactly(listOf("ATTEMPT_NOT_APPROVED", attempt.id, null, team.workspaceId))

        scenario.completed(team)
        runBillingTickService(Instant.now() + Duration.ofMinutes(2))
        assertThat(requireNotNull(subscriptions.findById(attempt.subscriptionId)).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
    }

    @Test
    fun `수동 확인이 걸린 갱신을 승인되지 않음으로 확정하면 미납 유예와 미납 알림이고 유예 끝에 종료 알림이 간다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewal = flagged(requireNotNull(root.id))

        resolveChargeAttemptService(command(renewal, ChargeResolution.NOT_APPROVED, "resolve-1", pgKey = null))

        val pastDue = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        assertThat(count("notifications WHERE type = 'SUBSCRIPTION_PAYMENT_DECLINED'")).isEqualTo(1)
        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))

        val ended = requireNotNull(subscriptions.findById(requireNotNull(root.id)))
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThat(count("notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID'")).isEqualTo(1)
        assertThat(count("billing_operator_actions")).isEqualTo(1)
    }

    @Test
    fun `같은 요청 키 재전송은 같은 기록을 돌려주고 효과는 한 번이며 반대 결과는 거절한다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)
        val command = command(attempt, ChargeResolution.APPROVED, "resolve-1")

        val first = resolveChargeAttemptService(command)
        val second = resolveChargeAttemptService(command)

        assertThat(second).isEqualTo(first)
        assertThat(count("billing_operator_actions")).isEqualTo(1)
        assertThat(count("billing_entitlement_grants WHERE source_kind = 'PAID'")).isEqualTo(1)
        assertThatThrownBy { resolveChargeAttemptService(command.copy(reason = "다른 사유")) }
            .isInstanceOf(BillingRequestKeyConflictException::class.java)
        assertThatThrownBy {
            resolveChargeAttemptService(command(attempt, ChargeResolution.NOT_APPROVED, "resolve-2", pgKey = null))
        }
            .isInstanceOf(BillingStateChangedException::class.java)
        assertThat(
            requireNotNull(attempts.findById(requireNotNull(attempt.id))).status,
        ).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(count("billing_operator_actions")).isEqualTo(1)
    }

    @Test
    fun `이미 확정된 시도에 다른 결과를 말하면 거절하고 수동 확인이 없는 확정 시도는 대상이 아니다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val paid = attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single()

        assertThatThrownBy { resolveChargeAttemptService(command(paid, ChargeResolution.APPROVED, "r-1")) }
            .isInstanceOf(BillingStateChangedException::class.java)
        jdbcTemplate.update("UPDATE billing_payment_attempts SET requires_manual_review = true WHERE id = ?", paid.id)
        assertThatThrownBy {
            resolveChargeAttemptService(command(paid, ChargeResolution.NOT_APPROVED, "r-2", pgKey = null))
        }
            .isInstanceOf(BillingStateChangedException::class.java)
        resolveChargeAttemptService(command(paid, ChargeResolution.APPROVED, "r-3", pgKey = paid.paymentKey))
        assertThat(requireNotNull(attempts.findById(requireNotNull(paid.id))).requiresManualReview).isFalse()
        assertThat(count("billing_operator_actions")).isEqualTo(1)
    }

    @Test
    fun `감사 기록을 쓰지 못하면 확정도 반영되지 않는다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)
        val tooLong = "가".repeat(501)

        assertThatThrownBy {
            resolveChargeAttemptService(command(attempt, ChargeResolution.APPROVED, "resolve-1").copy(reason = tooLong))
        }
            .isInstanceOf(DataAccessException::class.java)

        val after = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(after.status).isEqualTo(AttemptStatus.UNKNOWN)
        assertThat(after.requiresManualReview).isTrue()
        assertThat(
            requireNotNull(subscriptions.findById(attempt.subscriptionId)).status,
        ).isEqualTo(SubscriptionStatus.FREE)
        assertThat(count("billing_entitlement_grants WHERE source_kind = 'PAID'")).isZero()
        assertThat(count("billing_operator_actions")).isZero()
    }

    @Test
    fun `운영자가 아니면 없는 경로와 같은 404 로 거절한다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)

        assertThatThrownBy {
            resolveChargeAttemptService(
                command(attempt, ChargeResolution.APPROVED, "resolve-1").copy(operatorUserId = team.adminId),
            )
        }
            .isInstanceOf(NotOperatorException::class.java)
        assertThat(count("billing_operator_actions")).isZero()
    }

    @Test
    fun `운영자가 미승인으로 닫은 시도에 나중에 승인이 보이면 권한 없이 보상 환불하고 수동 확인을 다시 세우지 않는다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)
        resolveChargeAttemptService(command(attempt, ChargeResolution.NOT_APPROVED, "resolve-na", pgKey = null))
        val closed = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(closed.status).isEqualTo(AttemptStatus.FAILED)

        applyChargeResultHandler.apply(
            requireNotNull(closed.id),
            closed.claimGeneration,
            ChargeApproved(PG_KEY, Instant.now(), closed.amountKrw),
            Instant.now(),
        )

        val after = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(after.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(after.errorCode).isEqualTo(closed.errorCode)
        assertThat(after.paymentKey).isEqualTo(PG_KEY)
        assertThat(after.requiresManualReview).isFalse()
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(attempt.id)))
        assertThat(refund.reasonCode).isEqualTo("APPROVED_AFTER_DECLINE")
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))).isNull()
        assertThat(counts().reviewAttempts).isZero()
    }

    @Test
    fun `운영자가 미승인으로 닫은 시도를 승인으로 다시 확정하면 상태가 바뀌었다고 거절하고 환불도 만들지 않는다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)
        resolveChargeAttemptService(command(attempt, ChargeResolution.NOT_APPROVED, "resolve-na", pgKey = null))

        assertThatThrownBy { resolveChargeAttemptService(command(attempt, ChargeResolution.APPROVED, "resolve-ok")) }
            .isInstanceOf(BillingStateChangedException::class.java)

        val after = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(after.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(after.paymentKey).isNull()
        assertThat(refunds.findLatestByAttemptId(requireNotNull(attempt.id))).isNull()
    }

    @Test
    fun `망취소 의도가 남은 첫 구매를 운영자가 승인으로 확정하면 권한 없이 보상 환불로 돌려준다`() {
        val team = scenario.team()
        val attempt = reviewedFirstPurchase(team)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET net_cancel_requested_at = now() WHERE id = ?",
            attempt.id,
        )

        resolveChargeAttemptService(command(attempt, ChargeResolution.APPROVED, "resolve-net-cancel"))

        val settled = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(settled.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(settled.errorCode).isEqualTo(PaymentAttempt.COMPENSATION_REQUIRED)
        assertThat(settled.requiresManualReview).isFalse()
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))).isNull()
        assertThat(requireNotNull(subscriptions.findById(attempt.subscriptionId)).status)
            .isEqualTo(SubscriptionStatus.FREE)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT origin, reason_code, status FROM billing_refunds WHERE payment_attempt_id = ?",
                attempt.id,
            ),
        ).containsEntry("origin", "COMPENSATION").containsEntry("reason_code", "NET_CANCEL_REQUESTED")
            .containsEntry("status", "PENDING")
    }

    @Test
    fun `망취소 의도가 남은 갱신을 운영자가 승인으로 확정하면 그 시도를 닫아 환불하고 같은 회차에 새 주문번호로 다시 청구한다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        runBillingTickService(end + Duration.ofSeconds(1))
        val renewal = flagged(requireNotNull(root.id))
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET net_cancel_requested_at = now() WHERE id = ?",
            renewal.id,
        )

        resolveChargeAttemptService(command(renewal, ChargeResolution.APPROVED, "resolve-renewal-net-cancel"))

        val closed = requireNotNull(attempts.findById(requireNotNull(renewal.id)))
        assertThat(closed.status).isEqualTo(AttemptStatus.FAILED)
        assertThat(closed.errorCode).isEqualTo(ApplyChargeResultHandler.NET_CANCELED)
        assertThat(closed.paymentKey).isEqualTo(PG_KEY)
        assertThat(requireNotNull(refunds.findLatestByAttemptId(requireNotNull(renewal.id))).reasonCode)
            .isEqualTo("NET_CANCEL_REQUESTED")
        val next = attempts.findAllByCycleId(renewal.cycleId).single { it.id != renewal.id }
        assertThat(next.status).isEqualTo(AttemptStatus.PENDING)
        assertThat(next.orderId).isNotEqualTo(renewal.orderId)
        assertThat(requireNotNull(subscriptions.findById(requireNotNull(root.id))).status)
            .isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(count("notifications WHERE type = 'SUBSCRIPTION_PAYMENT_DECLINED'")).isZero()
    }

    private fun reviewedFirstPurchase(team: BillingScenario.Team): PaymentAttempt {
        pg.nextCharge(Charge.UNKNOWN_NO_EFFECT)
        scenario.completed(team)
        runBillingTickService()
        return flagged(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)?.id))
    }

    private fun flagged(subscriptionId: String): PaymentAttempt {
        val id = requireNotNull(
            jdbcTemplate.queryForObject(
                "UPDATE billing_payment_attempts SET requires_manual_review = true " +
                    "WHERE subscription_id = ? AND status = 'UNKNOWN' RETURNING id",
                String::class.java,
                subscriptionId,
            ),
        )
        return requireNotNull(attempts.findById(id))
    }

    private fun command(
        attempt: PaymentAttempt,
        outcome: ChargeResolution,
        requestKey: String,
        pgKey: String? = PG_KEY,
    ) = ResolveChargeAttemptCommand(operatorId, requireNotNull(attempt.id), outcome, pgKey, REASON, requestKey)

    private fun auditRows(): List<List<String?>> = jdbcTemplate.query(
        "SELECT action, target_id, pg_transaction_key, workspace_id FROM billing_operator_actions " +
            "WHERE operator_user_id = ? AND target_kind = 'ATTEMPT' AND reason = ?",
        { rs, _ -> listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) },
        operatorId,
        REASON,
    )

    private fun counts(): BillingWatchCounts {
        val now = java.time.Instant.now()
        return watchRepository.count(now, now - Duration.ofMinutes(15), now - Duration.ofHours(24), "TEST_MONTHLY_V1")
    }

    private fun count(tableAndWhere: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $tableAndWhere", Int::class.java))

    private companion object {
        const val PG_KEY = "pay_operator_confirmed"
        const val REASON = "PG 관리 화면에서 승인 확인(문의 #7)"
    }
}
