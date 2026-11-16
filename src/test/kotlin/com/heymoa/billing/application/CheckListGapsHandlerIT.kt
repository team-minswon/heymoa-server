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

/**
 * 거래 대사의 반대 방향(APP-1658). 우리 SUCCEEDED 승인·환불인데 PG 목록에 짝이 없는 것을 단건 조회로 확인하는지를 실제 PostgreSQL 로 본다.
 * 목록에서 거래를 빼는 것은 [ScriptedTransactionSource] 장부를 비워 두는 것이고, PG 쪽 사실은 [ScriptedBillingProvider] 장부다. 어떤 경우에도 우리
 * 승인·권한·구독을 바꾸거나 PG 로 승인·취소를 보내지 않는지를 함께 본다.
 *
 * 시험의 승인은 지금 시각에 났으니 수집 시계를 하루 남짓 뒤로 밀어, 그 승인의 날이 닫힌 날(어제나 그제)이 되게 한다.
 */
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
        // 수동 확인 플래그만 선다. 까닭은 확인 기록이 갖고 시도의 errorCode 는 덮지 않는다
        assertThat(flagged.errorCode).isEqualTo(attempt.errorCode)
        assertUntouched(attempt)
        // 새 청구·갱신·해지를 막는 기존 수동 확인 가드와 운영자 목록에 걸린다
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
        // 권한을 거두거나 환불을 만들지 않는다. 그 일은 목록에 취소 행이 있을 때만 하는 적용 절반의 일이다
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
        // 다시 취소를 보내지 않는다
        assertThat(pg.cancelRequests.get()).isEqualTo(1)
    }

    @Test
    fun `최근 건은 후보가 아니고 목록 지연 기준이 지난 다음 수집에서 본다`() {
        val attempt = purchase()
        // 한국 날짜 11-13 밤 10시에 승인됐다. 조회는 PG 승인을 첫 전송 날짜로 찾아 이 값과 무관하다
        jdbcTemplate.update("UPDATE billing_payment_attempts SET approved_at = ?", at("2026-11-13T22:00:00+09:00"))

        // 기준(6시간)이 지나지 않았다: 11-14 02:00
        collect(fixed("2026-11-14T02:00:00+09:00"))
        assertThat(gapRows()).isEmpty()
        assertThat(pg.findRequests.get()).isZero()

        // 기준이 지났다: 같은 날을 다시 읽을 때 본다(11-14 05:00)
        collect(fixed("2026-11-14T05:00:00+09:00"))
        assertThat(gapRows()).containsExactly(GapRow("ATTEMPT", "FOUND", null))
        assertThat(pg.findRequests.get()).isEqualTo(1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
    }

    @Test
    fun `끝까지 읽지 못한 날과 읽는 창 밖의 날은 목록에 없다고 말하지 않는다`() {
        purchase()
        jdbcTemplate.update("UPDATE billing_payment_attempts SET approved_at = ?", at("2026-11-13T10:00:00+09:00"))

        // 창(어제부터 사흘)이 11-14~11-16 이라 11-13 은 읽지 않는다
        collect(fixed("2026-11-17T12:00:00+09:00"))
        assertThat(pg.findRequests.get()).isZero()

        // 11-13 을 덜 읽었다
        source.nextResults[java.time.LocalDate.parse("2026-11-13")] = TransactionDayResult.Incomplete("SERVER_ERROR")
        collect(fixed("2026-11-14T12:00:00+09:00"))
        assertThat(gapRows()).isEmpty()
        assertThat(pg.findRequests.get()).isZero()

        // 다음 수집이 끝까지 읽으면 그날을 본다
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
        // 운영자가 PG 관리 화면에서 확인하고 수동 확인을 끝냈다
        jdbcTemplate.update("UPDATE billing_payment_attempts SET requires_manual_review = false")
        val finds = pg.findRequests.get()

        collect(later())
        collect(later())

        assertThat(gapRows()).hasSize(1)
        assertThat(pg.findRequests.get()).isEqualTo(finds)
        assertThat(gaps(BillingMetrics.GAP_QUARANTINED)).isEqualTo(quarantined + 1)
        assertThat(attemptOf(attempt).requiresManualReview).isFalse()
    }

    /** 승인·권한·구독이 그대로이고 승인을 다시 보내지 않았다. */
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

    /** 운영자 환불을 실행해 SUCCEEDED 로 만든다(우리 서버가 PG 에 취소를 한 번 보낸다). 환불 id. */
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

    /** 운영자 확인 목록(결제 이상 감시와 같은 질의)에 걸린 [kind] 대상 수. */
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

    /** 지금 승인한 시도의 날이 닫힌 날이 되고 목록 지연 기준도 지나는 시각. */
    private fun later(): Clock = Clock.fixed(Instant.now() + Duration.ofHours(30), ZoneOffset.UTC)

    private fun at(iso: String): java.sql.Timestamp = java.sql.Timestamp.from(OffsetDateTime.parse(iso).toInstant())

    private fun fixed(iso: String): Clock = Clock.fixed(OffsetDateTime.parse(iso).toInstant(), ZoneOffset.UTC)
}
