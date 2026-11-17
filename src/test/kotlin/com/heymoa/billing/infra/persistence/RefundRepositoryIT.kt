package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.RefundRepository
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import com.heymoa.support.fixture.BillingFixtures.Companion.id13
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

class RefundRepositoryIT(
    private val refunds: RefundRepository,
    private val attempts: PaymentAttemptRepository,
    private val billing: BillingFixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 승인에 효과 슬롯을 쥔 보상 환불이 있으면 둘째 보상 환불을 DB 가 거절한다`() {
        val approved = approvedAttempt()
        refunds.save(compensation(approved))

        assertThatThrownBy { refunds.save(compensation(approved)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("uq_billing_refunds_effect_slot")
    }

    @Test
    fun `보상 환불이 슬롯을 쥔 승인에 운영자 환불을 넣으면 origin 이 달라도 DB 가 거절한다`() {
        val approved = approvedAttempt()
        refunds.save(compensation(approved))

        // JDBC 경로라 Hibernate 의 제약 이름 접근자가 없어 드라이버 메시지의 제약 이름으로 봅니다
        assertThatThrownBy { insertUserRefund(approved) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("uq_billing_refunds_effect_slot")
    }

    @Test
    fun `보상 환불이 슬롯을 쥐고 있으면 새 구매 가드가 미정산으로 본다`() {
        val approved = approvedAttempt()
        assertThat(attempts.existsUnsettledBySubscriptionId(approved.subscriptionId)).isFalse()

        refunds.save(compensation(approved))

        assertThat(attempts.existsUnsettledBySubscriptionId(approved.subscriptionId)).isTrue()
        assertThat(refunds.findEffectSlotByAttemptId(requireNotNull(approved.id))?.status)
            .isEqualTo(RefundStatus.PENDING)
    }

    private fun approvedAttempt(): PaymentAttempt {
        val root = billing.root()
        val attempt = billing.attempt(billing.cycle(root), billing.method(root))
        val now = Instant.now()
        return attempts.save(attempt.apply { claim(now.plusSeconds(60)) }.apply { succeed("pay-${id13()}", now, now) })
    }

    private fun compensation(attempt: PaymentAttempt) =
        Refund.compensation(attempt, "idem-${id13()}", "CHARGES_HALTED", Instant.now())

    private fun insertUserRefund(attempt: PaymentAttempt) = jdbcTemplate.update(
        """
        INSERT INTO billing_refunds (id, subscription_id, contract_id, payment_attempt_id, provider, mode, merchant_id,
          amount_krw, origin, status, idempotency_key, reason_code, requested_by_user_id,
          next_attempt_at, claim_generation, requires_manual_review, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPERATOR', 'PENDING', ?, 'USER_REQUEST', ?, now(), 0, false, now(), now())
        """.trimIndent(),
        id13(),
        attempt.subscriptionId,
        attempt.contractId,
        attempt.id,
        attempt.scope.provider.name,
        attempt.scope.mode.name,
        attempt.scope.merchantId,
        attempt.amountKrw,
        "idem-${id13()}",
        id13(),
    )
}
