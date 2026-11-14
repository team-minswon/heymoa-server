package com.heymoa.billing.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate

class SubscriptionRepositoryIT(private val billing: BillingFixtures, private val jdbcTemplate: JdbcTemplate) :
    AbstractIntegrationTest() {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "current_period_start = now()",
            "current_period_end = now()",
            "billing_anchor_local_time = '10:00', billing_zone = 'Asia/Seoul'",
            "billing_anchor_day = 3",
        ],
    )
    fun `기간 짝이나 anchor 세 값 중 일부만 채운 root 는 DB 가 거절한다`(assignment: String) {
        val root = billing.root()

        assertThatThrownBy {
            jdbcTemplate.update("UPDATE billing_subscriptions SET $assignment WHERE id = ?", root.subscriptionId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("ck_billing_subscriptions_")
    }
}
