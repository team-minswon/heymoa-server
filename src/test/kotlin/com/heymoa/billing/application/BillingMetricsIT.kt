package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.presentation.scheduler.BillingCollectionScheduler
import com.heymoa.billing.presentation.scheduler.BillingTickScheduler
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RepoLayout
import com.heymoa.support.billing.BillingOperators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.Cancel
import com.heymoa.support.billing.ScriptedBillingProvider.Charge
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

/**
 * 결제 지표와 알림용 로그 줄(APP-1575). 카운터는 실제 결과 handler 가 반영한 만큼 오르고, 게이지는 결제 이상 감시가 센 값을 읽는다.
 * 알림이 읽을 줄은 공간·시도·주문으로 묶이고 금액·결제키·빌링키를 싣지 않는다.
 */
class BillingMetricsIT(
    private val runBillingTickService: RunBillingTickService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val watchBillingHandler: WatchBillingHandler,
    private val tickScheduler: BillingTickScheduler,
    private val collectionScheduler: BillingCollectionScheduler,
    private val operators: BillingOperators,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `승인 성공·거절·불명을 반영하면 결과별 카운터가 하나씩 오르고 불명·거절 줄은 공간·시도·주문으로 묶인다`() {
        MeterCapture().use { meters ->
            LogCapture(ApplyChargeResultHandler::class).use { log ->
                purchase(Charge.APPROVE)
                val declined = purchase(Charge.DECLINE)
                val unknown = purchase(Charge.UNKNOWN_NO_EFFECT)

                assertThat(meters.counter(BillingMetrics.CHARGE_RESULTS, "outcome", "approved")).isEqualTo(1.0)
                assertThat(meters.counter(BillingMetrics.CHARGE_RESULTS, "outcome", "declined")).isEqualTo(1.0)
                assertThat(meters.counter(BillingMetrics.CHARGE_RESULTS, "outcome", "unknown")).isEqualTo(1.0)
                assertGrouped(log.lines("결제 거절 반영 완료").single(), declined)
                assertGrouped(log.lines("결제 승인 결과 불명").single(), unknown)
                assertNoSecrets(log.messages())
            }
        }
    }

    @Test
    fun `환불 성공·거절을 반영하면 결과별 카운터가 하나씩 오르고 환불 줄은 공간·시도·주문으로 묶인다`() {
        val succeeded = purchase(Charge.APPROVE)
        val rejected = purchase(Charge.APPROVE)
        MeterCapture().use { meters ->
            LogCapture(ApplyRefundResultHandler::class).use { log ->
                refund(succeeded, Cancel.COMPLETE)
                refund(rejected, Cancel.REJECT)

                assertThat(meters.counter(BillingMetrics.REFUND_RESULTS, "outcome", "succeeded")).isEqualTo(1.0)
                assertThat(meters.counter(BillingMetrics.REFUND_RESULTS, "outcome", "rejected")).isEqualTo(1.0)
                assertGrouped(log.lines("결제 환불 반영 완료").single(), succeeded)
                assertGrouped(log.lines("결제 환불 거절 격리").single(), rejected)
                assertNoSecrets(log.messages())
            }
        }
    }

    @Test
    fun `결과 불명이 남아 있으면 게이지가 건수와 가장 오래된 것의 경과를 내고 확정되면 0 이 된다`() {
        val unknown = purchase(Charge.UNKNOWN_NO_EFFECT).attempt
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET first_dispatched_at = now() - interval '10 minutes' WHERE id = ?",
            unknown.id,
        )
        MeterCapture().use { meters ->
            watchBillingHandler.watch(Instant.now())
            assertThat(meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt")).isEqualTo(1.0)
            assertThat(meters.gauge(BillingMetrics.UNKNOWN_OLDEST_AGE)).isGreaterThanOrEqualTo(600.0)

            applyChargeResultHandler.apply(
                requireNotNull(unknown.id),
                unknown.claimGeneration,
                ChargeDeclined("REJECT_CARD_PAYMENT"),
                Instant.now(),
            )
            watchBillingHandler.watch(Instant.now())
            assertThat(meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt")).isEqualTo(0.0)
            assertThat(meters.gauge(BillingMetrics.UNKNOWN_OLDEST_AGE)).isEqualTo(0.0)
        }
    }

    @Test
    fun `같은 주문에 다른 결제 키의 승인이 또 오면 이중 승인 의심 줄을 공간·시도·주문으로 남긴다`() {
        val paid = purchase(Charge.APPROVE)
        LogCapture(ApplyChargeResultHandler::class).use { log ->
            applyChargeResultHandler.apply(
                requireNotNull(paid.attempt.id),
                paid.attempt.claimGeneration,
                ChargeApproved("other-payment-key", Instant.now(), paid.attempt.amountKrw),
                Instant.now(),
            )

            val line = log.lines("결제 이중 승인 의심").single()
            assertGrouped(line, paid)
            assertThat(line).contains("reason=APPROVAL_MISMATCH").doesNotContain("other-payment-key")
        }
    }

    @Test
    fun `건수 0 인 tick 도 tick 마다 하트비트가 하나씩 오른다`() {
        MeterCapture().use { meters ->
            tickScheduler.execute()
            tickScheduler.recover()
            tickScheduler.renew()
            collectionScheduler.collect()
            collectionScheduler.apply()

            listOf("execute", "recover", "renew", "collect", "apply").forEach {
                assertThat(meters.counter(BillingMetrics.TICK_RUNS, "tick", it)).`as`(it).isEqualTo(1.0)
            }
        }
    }

    @Test
    fun `알림이 읽을 결제 WARN 문구가 logging 표에 그대로 있다`() {
        val table = RepoLayout.current.file("harness/rules/logging.md").readText()
        ALERT_PHRASES.forEach { assertThat(table).contains("`$it: `") }
    }

    private data class Purchased(val workspaceId: String, val adminId: String, val attempt: PaymentAttempt)

    /** 공간 하나에서 카드를 등록하고 실행 tick 한 번으로 첫 승인을 [script] 대로 반영한다. */
    private fun purchase(script: Charge): Purchased {
        val team = scenario.team()
        pg.nextCharge(script)
        scenario.completed(team)
        runBillingTickService()
        val attemptId = jdbcTemplate.queryForObject(
            "SELECT a.id FROM billing_payment_attempts a JOIN billing_subscriptions s ON s.id = a.subscription_id " +
                "WHERE s.workspace_id = ?",
            String::class.java,
            team.workspaceId,
        )
        return Purchased(team.workspaceId, team.adminId, requireNotNull(attempts.findById(requireNotNull(attemptId))))
    }

    private fun refund(purchased: Purchased, script: Cancel) {
        pg.nextCancel(script)
        requestOperatorRefundService(
            RequestOperatorRefundCommand(
                purchased.adminId.also(operators::allow),
                requireNotNull(purchased.attempt.id),
                "문의로 환불",
                "refund-" + purchased.attempt.id,
            ),
        )
        runBillingTickService()
    }

    private fun assertGrouped(line: String, purchased: Purchased) {
        assertThat(line)
            .contains("workspaceId=${purchased.workspaceId}")
            .contains("attemptId=${purchased.attempt.id}")
            .contains("orderId=${purchased.attempt.orderId}")
    }

    private fun assertNoSecrets(messages: List<String>) {
        val paymentKeys = pg.approvals.values.map { it.paymentKey }
        val billingKeys = pg.sentCharges.map { it.billingKey.reveal() }
        assertThat(paymentKeys + billingKeys).isNotEmpty()
        messages.forEach { message ->
            assertThat(message).doesNotContain("amount").doesNotContain("billingKey").doesNotContain("paymentKey")
            (paymentKeys + billingKeys).forEach { assertThat(message).doesNotContain(it) }
        }
    }

    private companion object {
        val ALERT_PHRASES = listOf(
            "결제 승인 결과 불명",
            "결제 결과 모순 격리",
            "결제 환불 거절 격리",
            "결제 환불 결과 불명",
            "결제 환불 결과 모순 격리",
            "결제 카드 발급 결과 불명",
            "결제 이중 승인 의심",
        )
    }
}
