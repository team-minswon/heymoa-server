package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.EntitlementGrantRepository
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit

class EntitlementGrantRepositoryIT(
    private val grants: EntitlementGrantRepository,
    private val billing: BillingFixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
    private val period = BillingPeriod(now.minusSeconds(60), now.plusSeconds(3600))

    @Test
    fun `다른 root 의 승인을 근거로 PAID 를 지급하면 FK 가 거절한다`() {
        val a = billing.root()
        val attemptOfA = billing.attempt(billing.cycle(a), billing.method(a))
        val b = billing.root()

        assertThatThrownBy {
            grants.save(
                EntitlementGrant.paid(
                    b.subscriptionId,
                    requireNotNull(attemptOfA.id),
                    period,
                    60_000,
                    "TEST_MONTHLY_V1",
                ),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("fk_billing_entitlement_grants_attempt")
    }

    @Test
    fun `PAID 의 제공량 null 은 무제한으로 저장되고 FREE 의 null 제공량은 CHECK 가 거절한다`() {
        val root = billing.root()
        val attempt = billing.attempt(billing.cycle(root), billing.method(root))
        val paid = grants.save(
            EntitlementGrant.paid(root.subscriptionId, requireNotNull(attempt.id), period, null, "TEST_MONTHLY_V1"),
        )

        assertThat(
            grants.findEffective(root.subscriptionId, now).single {
                it.id == paid.id
            }.recordingAllowanceMs,
        ).isNull()
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO billing_entitlement_grants (id, subscription_id, source_kind, source_key, starts_at, " +
                    "ends_at, status, recording_allowance_ms, policy_version, created_at, updated_at) " +
                    "VALUES ('0FREENULL0001', ?, 'FREE', 'FREE:2026-11', now(), now() + interval '1 day', " +
                    "'ACTIVE', NULL, 'FREE_V1', now(), now())",
                root.subscriptionId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("ck_billing_entitlement_grants_allowance")
    }

    @Test
    fun `유효 지급은 기간 안이고 회수되지 않은 것만 돌려준다`() {
        val root = billing.root()
        val attempt = billing.attempt(billing.cycle(root), billing.method(root))
        val paid = grants.save(
            EntitlementGrant.paid(root.subscriptionId, requireNotNull(attempt.id), period, 60_000, "TEST_MONTHLY_V1"),
        )

        assertThat(grants.findEffective(root.subscriptionId, now).map { it.id }).containsExactly(paid.id)
        assertThat(grants.findEffective(root.subscriptionId, period.end)).isEmpty()

        grants.save(paid.apply { revoke(now) })
        assertThat(grants.findEffective(root.subscriptionId, now)).isEmpty()
        assertThat(grants.findBySourcePaymentAttemptId(requireNotNull(attempt.id))?.revokedAt).isNotNull()
    }
}
