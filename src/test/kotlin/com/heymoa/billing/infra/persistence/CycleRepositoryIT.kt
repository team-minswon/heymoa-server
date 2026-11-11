package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.CycleRepository
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class CycleRepositoryIT(
    private val cycles: CycleRepository,
    private val billing: BillingFixtures,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `root 당 OPEN cycle 은 하나라 둘째 OPEN 을 DB 가 거절한다`() {
        val root = billing.root()
        billing.cycle(root)

        assertThatThrownBy { billing.cycle(root) }
            .isInstanceOfSatisfying(DataIntegrityViolationException::class.java) {
                assertThat(it.violates(DbConstraint.BILLING_CYCLE_OPEN)).isTrue()
            }
    }

    @Test
    fun `OPEN 이 PAID 로 닫히면 새 OPEN 을 열 수 있고 OPEN 은 잠가서 다시 찾는다`() {
        val root = billing.root()
        val paid = billing.cycle(root)
        cycles.save(paid.apply { markPaid(BillingAnchor.firstPeriod(Instant.now())) })

        val next = billing.cycle(root)

        assertThat(next.cycleNumber).isEqualTo(2)
        assertThat(cycles.findById(requireNotNull(paid.id))?.period).isNotNull()
        val locked = transactionTemplate.execute { cycles.findOpenBySubscriptionIdForUpdate(root.subscriptionId) }
        assertThat(locked?.id).isEqualTo(next.id)
    }

    @Test
    fun `다른 root 의 계약으로 cycle 을 만들면 FK 가 거절한다`() {
        val a = billing.root()
        val b = billing.root()

        assertThatThrownBy { billing.cycle(a, contract = b.contract) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("fk_billing_cycles_contract")
    }
}
