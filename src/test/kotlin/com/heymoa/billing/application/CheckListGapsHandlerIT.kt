package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.ScriptedBillingProvider.CancelEffect
import com.heymoa.support.billing.ScriptedTransactionSource
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CheckListGapsHandlerIT(
    private val collect: CollectTransactionsService,
    private val runBillingTickService: RunBillingTickService,
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val operators: Operators,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val source: ScriptedTransactionSource,
    private val jdbcTemplate: JdbcTemplate,
    private val applyChargeResultHandler: ApplyChargeResultHandler,
) : AbstractIntegrationTest() {
    private lateinit var adminId: String

    @BeforeEach
    fun reset() {
        pg.reset()
        source.reset()
    }

    @AfterEach
    fun verify() {
        pg.verifyNoCallInTransaction()
        source.verifyNoCallInTransaction()
    }

    @Test
    fun `목록에서 빠진 승인이 단건 조회로 같은 사실이면 목록 누락으로 닫고 수동 확인도 효과도 만들지 않는다`() {
        val attempt = purchase()
        val found = gaps(BillingMetrics.GAP_FOUND)

        collect(later())

        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "FOUND", null))
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(gaps(BillingMetrics.GAP_FOUND)).isEqualTo(found + 1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
        assertUntouched(attempt)
    }

    @Test
    fun `목록에 짝이 있는 승인은 후보가 아니라 조회하지 않는다`() {
        val attempt = purchase()
        source.add(
            "t1",
            requireNotNull(attempt.approvedAt),
            "DONE",
            attempt.amountKrw,
            attempt.paymentKey,
            attempt.orderId,
        )

        collect(later())

        assertThat(gapRows()).isEmpty()
        assertThat(pg.findRequests.get()).isZero()
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
    }

    @Test
    fun `단건 조회에서도 없으면 격리해 수동 확인을 세우되 승인·권한·구독은 그대로 두고 아무것도 보내지 않는다`() {
        val attempt = purchase()
        pg.lookupVisible = false
        val quarantined = gaps(BillingMetrics.GAP_QUARANTINED)

        collect(later())

        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "QUARANTINED", "LOOKUP_NOT_FOUND"))
        assertThat(gaps(BillingMetrics.GAP_QUARANTINED)).isEqualTo(quarantined + 1)
        val flagged = attemptOf(attempt)
        assertThat(flagged.requiresManualReview).isTrue()
        assertThat(flagged.errorCode).isEqualTo(attempt.errorCode)
        assertUntouched(attempt)
        assertThat(attempts.existsUnsettledBySubscriptionId(attempt.subscriptionId)).isTrue()
        assertThat(reviewCount("ATTEMPT")).isEqualTo(1)
    }

    @Test
    fun `단건 조회가 다른 금액을 주면 격리한다`() {
        val attempt = purchase()
        pg.approvals.replaceAll { _, approved -> approved.copy(amountKrw = approved.amountKrw + 1) }

        collect(later())

        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "QUARANTINED", "AMOUNT_MISMATCH"))
        assertThat(attemptOf(attempt).requiresManualReview).isTrue()
        assertUntouched(attempt)
    }

    @Test
    fun `우리 환불 없이 PG 에서 취소된 승인은 격리하고 우리 기록은 그대로 둔다`() {
        val attempt = purchase()
        pg.cancels[CancelEffect(attempt.orderId, attempt.amountKrw)] = CancelCompleted("tx-ext-1", Instant.now())

        collect(later())

        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "QUARANTINED", "CANCELED"))
        assertThat(attemptOf(attempt).requiresManualReview).isTrue()
        assertUntouched(attempt)
        assertThat(count("billing_refunds")).isZero()
        assertThat(pg.cancelRequests.get()).isZero()
    }

    @Test
    fun `우리 환불이 있는 승인과 그 환불은 목록에 없어도 조회로 확인해 일치로 닫는다`() {
        val attempt = purchase()
        val refund = succeededOperatorRefund(attempt)

        collect(later())

        assertThat(gapRows()).containsExactlyInAnyOrder(
            GapRow("ATTEMPT", "FOUND", null),
            GapRow("REFUND", "FOUND", null),
        )
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(pg.findCancelRequests.get()).isEqualTo(1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
        assertThat(requireNotNull(refunds.findById(requireNotNull(refund))).requiresManualReview).isFalse()
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
    }

    @Test
    fun `거절로 닫은 시도의 늦은 승인을 돌려준 보상 환불도 목록에 없으면 조회로 확인해 일치로 닫는다`() {
        val team = scenario.team()
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        scenario.completed(team)
        runBillingTickService()
        val attemptId = jdbcTemplate.queryForObject("SELECT id FROM billing_payment_attempts", String::class.java)
        val declined = requireNotNull(attempts.findById(requireNotNull(attemptId)))
        assertThat(declined.status).isEqualTo(AttemptStatus.FAILED)
        val approved = ChargeApproved("pay-late", Instant.now(), declined.amountKrw)
        pg.approvals[ScriptedBillingProvider.Effect(declined.orderId, declined.amountKrw)] = approved
        applyChargeResultHandler.apply(requireNotNull(declined.id), declined.claimGeneration, approved, Instant.now())
        runBillingTickService(Instant.now() + Duration.ofMinutes(1))
        val refund = requireNotNull(refunds.findLatestByAttemptId(requireNotNull(declined.id)))
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)

        collect(later())

        assertThat(gapRows()).containsExactly(GapRow("REFUND", "FOUND", null))
        assertThat(requireNotNull(refunds.findById(requireNotNull(refund.id))).requiresManualReview).isFalse()
        assertThat(attemptOf(declined).requiresManualReview).isFalse()
    }

    @Test
    fun `환불을 조회가 못 찾으면 그 환불을 격리하고 수동 확인을 세운다`() {
        val attempt = purchase()
        val refundId = requireNotNull(succeededOperatorRefund(attempt))
        pg.cancelLookupVisible = false

        collect(later())

        assertThat(gapRows()).containsExactlyInAnyOrder(
            GapRow("ATTEMPT", "FOUND", null),
            GapRow("REFUND", "QUARANTINED", "LOOKUP_NOT_FOUND"),
        )
        val refund = requireNotNull(refunds.findById(refundId))
        assertThat(refund.requiresManualReview).isTrue()
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        assertThat(reviewCount("REFUND")).isEqualTo(1)
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
    }

    @Test
    fun `최근 건은 후보가 아니고 목록 지연 기준이 지난 다음 수집에서 본다`() {
        val attempt = purchase()
        jdbcTemplate.update("UPDATE billing_payment_attempts SET approved_at = ?", at("2026-11-13T22:00:00+09:00"))

        collect(fixed("2026-11-14T02:00:00+09:00"))
        assertThat(gapRows()).isEmpty()
        assertThat(pg.findRequests.get()).isZero()

        collect(fixed("2026-11-14T05:00:00+09:00"))
        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "FOUND", null))
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
    }

    @Test
    fun `끝까지 읽지 못한 날과 읽는 창 밖의 날은 목록에 없다고 말하지 않는다`() {
        purchase()
        jdbcTemplate.update("UPDATE billing_payment_attempts SET approved_at = ?", at("2026-11-13T10:00:00+09:00"))

        collect(fixed("2026-11-28T12:00:00+09:00"))
        assertThat(pg.findRequests.get()).isZero()

        source.nextResults[java.time.LocalDate.parse("2026-11-13")] = TransactionDayResult.Incomplete("SERVER_ERROR")
        collect(fixed("2026-11-14T12:00:00+09:00"))
        assertThat(gapRows()).isEmpty()
        assertThat(pg.findRequests.get()).isZero()

        collect(fixed("2026-11-14T12:00:00+09:00"))
        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "FOUND", null))
    }

    @Test
    fun `조회가 결과 불명이면 적지 않고 격리도 하지 않으며 다음 수집이 다시 본다`() {
        val attempt = purchase()
        pg.lookupFails = true

        collect(later())

        assertThat(gapRows()).isEmpty()
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()

        pg.lookupFails = false
        collect(later())

        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "FOUND", null))
        assertThat(pg.findRequests.get()).isEqualTo(2)
    }

    @Test
    fun `같은 날을 다시 읽어도 한 번만 반영하고 운영자가 푼 수동 확인을 다시 세우지 않는다`() {
        val attempt = purchase()
        pg.lookupVisible = false
        val quarantined = gaps(BillingMetrics.GAP_QUARANTINED)
        collect(later())
        assertThat(attemptOf(attempt).requiresManualReview).isTrue()
        jdbcTemplate.update("UPDATE billing_payment_attempts SET requires_manual_review = false")
        val finds = pg.findRequests.get()

        collect(later())
        collect(later())

        assertThat(gapRows()).hasSize(1)
        assertThat(pg.findRequests.get()).isEqualTo(finds)
        assertThat(gaps(BillingMetrics.GAP_QUARANTINED)).isEqualTo(quarantined + 1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
    }

    private fun assertUntouched(attempt: PaymentAttempt) {
        val current = attemptOf(attempt)
        assertThat(current.status).isEqualTo(AttemptStatus.SUCCEEDED)
        assertThat(current.paymentKey).isEqualTo(attempt.paymentKey)
        assertThat(
            grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.status,
        ).isEqualTo(GrantStatus.ACTIVE)
        assertThat(
            requireNotNull(subscriptions.findById(attempt.subscriptionId)).status,
        ).isEqualTo(SubscriptionStatus.ACTIVE)
        assertThat(pg.chargeRequests.get()).isEqualTo(1)
        assertThat(pg.approvals).hasSize(1)
    }

    private fun purchase(): PaymentAttempt {
        val team = scenario.team()
        adminId = team.adminId
        scenario.completed(team)
        runBillingTickService()
        val attemptId = jdbcTemplate.queryForObject("SELECT id FROM billing_payment_attempts", String::class.java)
        val attempt = requireNotNull(attempts.findById(requireNotNull(attemptId)))
        assertThat(attempt.status).isEqualTo(AttemptStatus.SUCCEEDED)
        return attempt
    }

    private fun succeededOperatorRefund(attempt: PaymentAttempt): String? {
        val requested = requestOperatorRefundService(
            RequestOperatorRefundCommand(
                adminId.also(operators::allow),
                requireNotNull(attempt.id),
                "문의로 환불",
                "refund-1",
            ),
        )
        runBillingTickService()
        val refund = requireNotNull(refunds.findById(requested.refundId))
        assertThat(refund.status).isEqualTo(RefundStatus.SUCCEEDED)
        return refund.id
    }

    private data class GapRow(val kind: String, val outcome: String, val reason: String?)

    private fun gapRows(): List<GapRow> = jdbcTemplate.query(
        """
        SELECT CASE WHEN payment_attempt_id IS NOT NULL THEN 'ATTEMPT' ELSE 'REFUND' END AS kind, outcome, reason
          FROM billing_list_gap_checks ORDER BY 1, 2
        """.trimIndent(),
    ) { rs, _ -> GapRow(rs.getString("kind"), rs.getString("outcome"), rs.getString("reason")) }

    private fun reviewCount(kind: String): Int = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM billing_${if (kind == "ATTEMPT") "payment_attempts" else "refunds"} WHERE requires_manual_review",
            Int::class.java,
        ),
    )

    private fun gaps(outcome: String): Double =
        Metrics.globalRegistry.counter(BillingMetrics.COLLECTION_GAP_RESULTS, "outcome", outcome).count()

    private fun attemptOf(attempt: PaymentAttempt) = requireNotNull(attempts.findById(requireNotNull(attempt.id)))

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private fun later(): Clock = Clock.fixed(Instant.now() + Duration.ofHours(30), ZoneOffset.UTC)

    private fun at(iso: String): java.sql.Timestamp = java.sql.Timestamp.from(OffsetDateTime.parse(iso).toInstant())

    private fun fixed(iso: String): Clock = Clock.fixed(OffsetDateTime.parse(iso).toInstant(), ZoneOffset.UTC)
}
