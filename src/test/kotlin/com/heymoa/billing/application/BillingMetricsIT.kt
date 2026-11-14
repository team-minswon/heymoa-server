package com.heymoa.billing.application

import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.presentation.scheduler.BillingCollectionScheduler
import com.heymoa.billing.presentation.scheduler.BillingTickScheduler
import com.heymoa.shared.application.ProductEventName
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.RepoLayout
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.RecordedProductEvents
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
import java.time.Duration
import java.time.Instant

/**
 * 결제 지표와 알림용 로그 줄(APP-1575). 카운터는 실제 결과 handler 가 반영한 만큼 오르고, 게이지는 결제 이상 감시가 센 값을 읽는다.
 * 알림이 읽을 줄은 공간·시도·주문으로 묶이고 결제키·빌링키를 싣지 않는다. 결제 완료·환불 완료 줄은 결제 하나에 한 번이고 금액을 싣는다.
 */
class BillingMetricsIT(
    private val runBillingTickService: RunBillingTickService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val subscriptions: SubscriptionRepository,
    private val watchBillingHandler: WatchBillingHandler,
    private val tickScheduler: BillingTickScheduler,
    private val collectionScheduler: BillingCollectionScheduler,
    private val operators: Operators,
    private val attempts: PaymentAttemptRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val productEvents: RecordedProductEvents,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        productEvents.clear()
    }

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
                assertThat(log.lines("결제 환불 반영 완료").single()).contains("amountKrw=${succeeded.attempt.amountKrw}")
                assertGrouped(log.lines("결제 환불 거절 격리").single(), rejected)
                assertNoSecrets(log.messages())
            }
        }
    }

    @Test
    fun `첫 구매와 갱신 승인은 결제마다 결제 완료 줄 하나를 결제자·금액·종류와 남기고 같은 승인을 다시 반영해도 늘지 않는다`() {
        LogCapture(ApplyChargeResultHandler::class).use { log ->
            val paid = purchase(Charge.APPROVE)
            val end = requireNotNull(
                requireNotNull(subscriptions.findByWorkspaceId(paid.workspaceId)).currentPeriod,
            ).end
            assertThat(runBillingRenewalTickService(end)).isEqualTo(1)
            // 갱신 시도의 실행 시각(갱신 tick 의 시계)보다 뒤로 둔다 — 시계마다 그 자리에서 옮겨지므로 같은 시각을 주면 앞설 수 있다
            runBillingTickService(end + Duration.ofMinutes(1))
            // 이미 SUCCEEDED 인 시도에 같은 승인이 또 와도(복구·대사 재조회) 줄을 더 남기지 않는다
            applyChargeResultHandler.apply(
                requireNotNull(paid.attempt.id),
                paid.attempt.claimGeneration,
                ChargeApproved(
                    requireNotNull(attempts.findById(requireNotNull(paid.attempt.id))?.paymentKey),
                    Instant.now(),
                    paid.attempt.amountKrw,
                ),
                Instant.now(),
            )

            val lines = log.lines("결제 승인 반영 완료")
            assertThat(lines).hasSize(2)
            assertThat(lines[0]).contains("kind=PURCHASE").contains("attemptId=${paid.attempt.id}")
            assertThat(lines[1]).contains("kind=RENEWAL")
            lines.forEach {
                assertThat(it)
                    .contains("workspaceId=${paid.workspaceId}")
                    .contains("userId=${paid.adminId}")
                    .contains("amountKrw=${paid.attempt.amountKrw}")
            }
            assertNoSecrets(log.messages())
        }
    }

    @Test
    fun `응답을 잃은 승인이 복구 조회로 확정돼도 결제 완료 줄은 하나다`() {
        val team = scenario.team()
        pg.nextCharge(Charge.LOSE_RESPONSE)
        scenario.completed(team)
        val start = Instant.now()
        LogCapture(ApplyChargeResultHandler::class).use { log ->
            runBillingTickService(start)
            recoverBillingTickService(start + Duration.ofMinutes(5))
            recoverBillingTickService(start + Duration.ofMinutes(10))

            assertThat(log.lines("결제 승인 반영 완료").single())
                .contains("workspaceId=${team.workspaceId}")
                .contains("userId=${team.adminId}")
                .contains("kind=PURCHASE")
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

    /** 제품 사건은 알림 줄과 같은 자리·같은 「한 번」 규칙이다. 사람은 결제자이고 속성은 종류·금액·사유뿐이다(카드·주문·거래 id 없음). */
    @Test
    fun `카드 제출·첫 구매 승인·환불·환불 종료가 제품 사건을 하나씩 남기고 같은 승인을 다시 반영해도 늘지 않는다`() {
        val paid = purchase(Charge.APPROVE)
        applyChargeResultHandler.apply(
            requireNotNull(paid.attempt.id),
            paid.attempt.claimGeneration,
            ChargeApproved(
                requireNotNull(attempts.findById(requireNotNull(paid.attempt.id))?.paymentKey),
                Instant.now(),
                paid.attempt.amountKrw,
            ),
            Instant.now(),
        )
        refund(paid, Cancel.COMPLETE)

        val events = eventsOf(paid)
        assertThat(events.map { it.name }).containsExactly(
            ProductEventName.BILLING_CARD_SUBMITTED,
            ProductEventName.BILLING_PAYMENT_APPROVED,
            ProductEventName.BILLING_PAYMENT_REFUNDED,
            ProductEventName.BILLING_SUBSCRIPTION_ENDED,
        )
        assertThat(events.map { it.properties }).containsExactly(
            mapOf("purpose" to "purchase"),
            mapOf("kind" to "purchase", "amount_krw" to paid.attempt.amountKrw),
            mapOf("origin" to "operator", "amount_krw" to paid.attempt.amountKrw),
            mapOf("reason" to "refunded"),
        )
        assertThat(events.map { it.userId }).containsOnly(paid.adminId)
    }

    @Test
    fun `갱신 승인과 해지 예약 뒤 기간 만료가 제품 사건을 남긴다`() {
        val paid = purchase(Charge.APPROVE)
        val renewed = renewOnce(paid)
        val root = requireNotNull(subscriptions.findByWorkspaceId(paid.workspaceId))
        cancelBillingSubscriptionService(
            ChangeBillingSubscriptionCommand(paid.workspaceId, paid.adminId, "cancel-1", root.version),
        )
        runBillingRenewalTickService(
            requireNotNull(requireNotNull(subscriptions.findByWorkspaceId(paid.workspaceId)).currentPeriod).end,
        )

        val events = eventsOf(paid).drop(2)
        assertThat(events.map { it.name to it.properties }).containsExactly(
            ProductEventName.BILLING_PAYMENT_APPROVED to mapOf("kind" to "renewal", "amount_krw" to renewed),
            ProductEventName.BILLING_SUBSCRIPTION_ENDED to mapOf("reason" to "canceled"),
        )
        assertThat(events.map { it.userId }).containsOnly(paid.adminId)
    }

    @Test
    fun `갱신 확정 거절 뒤 미납 유예가 끝나면 unpaid 종료 사건을 남긴다`() {
        val paid = purchase(Charge.APPROVE)
        pg.nextCharge(Charge.DECLINE)
        renewOnce(paid)
        val pastDue = requireNotNull(subscriptions.findByWorkspaceId(paid.workspaceId))
        assertThat(eventsOf(paid).map { it.name }).doesNotContain(ProductEventName.BILLING_SUBSCRIPTION_ENDED)
        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))

        assertThat(eventsOf(paid).drop(2).map { it.name to it.properties }).containsExactly(
            ProductEventName.BILLING_PAYMENT_DECLINED to mapOf("kind" to "renewal", "reason" to "card"),
            ProductEventName.BILLING_SUBSCRIPTION_ENDED to mapOf("reason" to "unpaid"),
        )
        assertThat(eventsOf(paid).map { it.userId }).containsOnly(paid.adminId)
    }

    @Test
    fun `첫 구매 확정 거절은 결제자의 거절 사건 하나를 남긴다`() {
        val declined = purchase(Charge.DECLINE)

        assertThat(eventsOf(declined).map { Triple(it.name, it.userId, it.properties) }).containsExactly(
            Triple(ProductEventName.BILLING_CARD_SUBMITTED, declined.adminId, mapOf("purpose" to "purchase")),
            Triple(
                ProductEventName.BILLING_PAYMENT_DECLINED,
                declined.adminId,
                mapOf("kind" to "purchase", "reason" to "card"),
            ),
        )
    }

    @Test
    fun `결과 불명은 거절 사건을 남기지 않고 뒤에 빌링키 없음으로 확정되면 한 번만 남긴다`() {
        val unknown = purchase(Charge.UNKNOWN_NO_EFFECT)
        assertThat(eventsOf(unknown).map { it.name }).containsExactly(ProductEventName.BILLING_CARD_SUBMITTED)

        repeat(2) {
            applyChargeResultHandler.apply(
                requireNotNull(unknown.attempt.id),
                unknown.attempt.claimGeneration,
                ChargeDeclined("U309", keyMissing = true),
                Instant.now(),
            )
        }

        assertThat(eventsOf(unknown).drop(1).map { it.name to it.properties }).containsExactly(
            ProductEventName.BILLING_PAYMENT_DECLINED to mapOf("kind" to "purchase", "reason" to "key_missing"),
        )
    }

    private fun eventsOf(paid: Purchased) =
        productEvents.events.filter { it.workspaceId == paid.workspaceId && it.name.name.startsWith("BILLING_") }

    /** 기간 끝에 갱신을 열고 실행 tick 으로 갱신 승인을 보낸다. 갱신 금액을 돌려준다. */
    private fun renewOnce(paid: Purchased): Long {
        val end = requireNotNull(requireNotNull(subscriptions.findByWorkspaceId(paid.workspaceId)).currentPeriod).end
        assertThat(runBillingRenewalTickService(end)).isEqualTo(1)
        runBillingTickService(end + Duration.ofMinutes(1))
        return paid.attempt.amountKrw
    }

    private fun assertNoSecrets(messages: List<String>) {
        val paymentKeys = pg.approvals.values.map { it.paymentKey }
        val billingKeys = pg.sentCharges.map { it.billingKey.reveal() }
        assertThat(paymentKeys + billingKeys).isNotEmpty()
        messages.forEach { message ->
            assertThat(message).doesNotContain("billingKey").doesNotContain("paymentKey")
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
