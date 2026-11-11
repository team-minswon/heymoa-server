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
    fun `발급 대기 등록은 한 번만 집히고 만료 sweep 은 시작 전 등록만 고른다`() {
        val now = Instant.now()
        val issuingRoot = billing.root()
        val cycle = billing.cycle(issuingRoot)
        val issuing = setups.save(
            billing.setup(issuingRoot, expiresAt = now.minusSeconds(1)).apply {
                authorize(byteArrayOf(1), null, byteArrayOf(2))
                requestIssue(requireNotNull(cycle.id), now)
            },
        )
        val expired = billing.setup(billing.root(), expiresAt = now.minusSeconds(1))

        val claimed = setups.claimDue(
            now.plusSeconds(1),
            now.plusSeconds(60),
            10,
            setOf(issuingRoot.subscription.workspaceId),
        )

        assertThat(claimed.map { it.id }).containsExactly(issuing.id)
        assertThat(claimed.single().claimGeneration).isEqualTo(1)
        assertThat(claimed.single().status).isEqualTo(SetupStatus.ISSUING)
        assertThat(
            setups.claimDue(now.plusSeconds(1), now.plusSeconds(60), 10, setOf(issuingRoot.subscription.workspaceId)),
        ).isEmpty()
        // ISSUING 은 만료 시각이 지나도 sweep 대상이 아니다
        assertThat(setups.findExpiredBeforeStartIds(now, 10)).containsExactly(expired.id)
    }
}
