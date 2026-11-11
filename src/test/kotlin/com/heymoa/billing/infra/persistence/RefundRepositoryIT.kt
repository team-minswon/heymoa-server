package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.RefundRepository
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import com.heymoa.support.fixture.BillingFixtures.Companion.id13
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

/** 승인 한 건에 환불 효과 슬롯 하나(origin 합산)는 실제 PostgreSQL 의 부분 UNIQUE 만 보장한다. */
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
            .isInstanceOfSatisfying(DataIntegrityViolationException::class.java) {
                assertThat(it.violates(DbConstraint.BILLING_REFUND_EFFECT_SLOT)).isTrue()
            }
    }

    @Test
    fun `보상 환불이 슬롯을 쥔 승인에 사용자 환불을 넣으면 origin 이 달라도 DB 가 거절한다`() {
        val approved = approvedAttempt()
        refunds.save(compensation(approved))

        // JDBC 경로라 Hibernate 의 제약 이름 접근자가 없다 — 드라이버 메시지의 제약 이름으로 본다
        assertThatThrownBy { insertUserRefund(approved) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining(DbConstraint.BILLING_REFUND_EFFECT_SLOT.constraintName)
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
        return attempts.save(attempt.apply { claim(now.plusSeconds(60)) }.apply { succeed("pay-${id13()}", now) })
    }

    private fun compensation(attempt: PaymentAttempt) =
        Refund.compensation(attempt, "idem-${id13()}", "fake-v1", "CHARGES_HALTED", Instant.now())

    // USER 환불 명령(APP-1559)은 아직 없으므로 행만 SQL 로 넣는다
    private fun insertUserRefund(attempt: PaymentAttempt) = jdbcTemplate.update(
        """
        INSERT INTO billing_refunds (id, subscription_id, contract_id, payment_attempt_id, provider, mode, merchant_id,
          amount_krw, origin, status, idempotency_key, reason_code, requested_by_user_id, request_contract_version,
          next_attempt_at, claim_generation, requires_manual_review, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'USER', 'PENDING', ?, 'USER_REQUEST', ?, 'fake-v1', now(), 0, false, now(), now())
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
