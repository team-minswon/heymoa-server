package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.SetupRepository
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class SetupRepositoryIT(private val setups: SetupRepository, private val billing: BillingFixtures) :
    AbstractIntegrationTest() {
    @Test
    fun `root 당 진행 중 등록은 하나라 둘째를 DB 가 거절하고 취소하면 다시 열 수 있다`() {
        val root = billing.root()
        val first = billing.setup(root)

        assertThatThrownBy { billing.setup(root) }
            .isInstanceOfSatisfying(DataIntegrityViolationException::class.java) {
                assertThat(it.violates(DbConstraint.BILLING_SETUP_IN_PROGRESS)).isTrue()
            }

        setups.save(first.apply { cancel("USER_CANCELED") })
        val second = billing.setup(root)

        assertThat(setups.findInProgressBySubscriptionId(root.subscriptionId)?.id).isEqualTo(second.id)
    }

    @Test
    fun `만료 sweep 은 시작 전 등록만, 버려진 발급은 리스가 지난 발급 중 등록만 고른다`() {
        val now = Instant.now()
        val issuingRoot = billing.root()
        val cycle = billing.cycle(issuingRoot)
        val issuing = setups.save(
            billing.setup(issuingRoot, expiresAt = now.minusSeconds(1)).apply {
                startIssue(requireNotNull(cycle.id), now.plusSeconds(60))
            },
        )
        val expired = billing.setup(billing.root(), expiresAt = now.minusSeconds(1))

        // ISSUING 은 만료 시각이 지나도 sweep 대상이 아니다
        assertThat(setups.findExpiredBeforeStartIds(now, 10)).containsExactly(expired.id)
        assertThat(setups.findAbandonedIssuingIds(now, 10)).isEmpty()
        assertThat(setups.findAbandonedIssuingIds(now.plusSeconds(61), 10)).containsExactly(issuing.id)
        assertThat(requireNotNull(setups.findById(requireNotNull(issuing.id))).status).isEqualTo(SetupStatus.ISSUING)
    }
}
