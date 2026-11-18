package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.BillingFixtures
import com.heymoa.support.fixture.BillingFixtures.Companion.id13
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PaymentAttemptRepositoryIT(
    private val attempts: PaymentAttemptRepository,
    private val billing: BillingFixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private fun <T> inTx(block: () -> T): T = requireNotNull(transactionTemplate.execute { block() })

    @Test
    fun `같은 cycle 에 효과 슬롯을 쥔 시도가 있으면 둘째 시도를 DB 가 거절한다`() {
        val root = billing.root()
        val cycle = billing.cycle(root)
        val method = billing.method(root)
        billing.attempt(cycle, method, attemptNumber = 1)

        assertThatThrownBy { billing.attempt(cycle, method, attemptNumber = 2) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("uq_billing_payment_attempts_effect_slot")
    }

    @Test
    fun `확정 실패 뒤에는 같은 cycle 에 새 시도를 넣을 수 있다`() {
        val root = billing.root()
        val cycle = billing.cycle(root)
        val method = billing.method(root)
        val first = billing.attempt(cycle, method, attemptNumber = 1)
        val now = Instant.now()
        val claimed = attempts.claimDue(
            now.plusSeconds(1),
            now.plusSeconds(60),
            10,
        ).single {
            it.id ==
                first.id
        }
        attempts.save(claimed.apply { fail("CARD_DECLINED", now) })

        val second = billing.attempt(cycle, method, attemptNumber = 2)

        assertThat(attempts.findAllByCycleId(requireNotNull(cycle.id)).map { it.status })
            .containsExactly(AttemptStatus.FAILED, AttemptStatus.PENDING)
        assertThat(second.id).isNotNull()
    }

    @Test
    fun `다른 root 의 cycle 이나 수단을 참조하는 시도를 FK 가 거절한다`() {
        val a = billing.root()
        val b = billing.root()
        val cycleOfA = billing.cycle(a)
        val methodOfB = billing.method(b)

        assertThatThrownBy {
            insertAttempt(a.subscriptionId, requireNotNull(cycleOfA.id), a.contractId, requireNotNull(methodOfB.id))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .rootCause().hasMessageContaining("fk_billing_payment_attempts_method")
    }

    @Test
    fun `두 트랜잭션이 동시에 집어도 한 시도는 한쪽만 가져간다`() {
        val root = billing.root()
        val attempt = billing.attempt(billing.cycle(root), billing.method(root))
        val now = Instant.now().plusSeconds(1)
        val leaseUntil = now.plusSeconds(60)

        val firstClaimed = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit<List<String?>> {
                inTx {
                    attempts.claimDue(now, leaseUntil, 10).map { it.id }.also {
                        firstClaimed.countDown()
                        secondDone.await(5, TimeUnit.SECONDS)
                    }
                }
            }
            assertThat(firstClaimed.await(5, TimeUnit.SECONDS)).isTrue()
            val second = executor.submit<List<String?>> {
                inTx {
                    attempts.claimDue(now, leaseUntil, 10).map { it.id }
                }.also { secondDone.countDown() }
            }

            assertThat(second.get(5, TimeUnit.SECONDS)).isEmpty()
            assertThat(first.get(5, TimeUnit.SECONDS)).containsExactly(attempt.id)
        } finally {
            executor.shutdownNow()
        }

        val claimed = requireNotNull(attempts.findById(requireNotNull(attempt.id)))
        assertThat(claimed.status).isEqualTo(AttemptStatus.PROCESSING)
        assertThat(claimed.claimGeneration).isEqualTo(1)
        assertThat(attempts.claimDue(now, leaseUntil, 10)).isEmpty()
        assertThat(attempts.claimRecoverable(now, leaseUntil, 10)).isEmpty()
    }

    @Test
    fun `리스가 지난 PROCESSING 과 예정 시각이 된 UNKNOWN 은 복구 tick 이 세대를 올려 다시 집는다`() {
        val root = billing.root()
        val method = billing.method(root)
        val stale = billing.attempt(billing.cycle(root), method)
        val otherRoot = billing.root()
        val unknown = billing.attempt(billing.cycle(otherRoot), billing.method(otherRoot))
        val now = Instant.now().plusSeconds(1)
        attempts.claimDue(
            now,
            now.plusSeconds(10),
            10,
        )
        val claimedUnknown = requireNotNull(attempts.findById(requireNotNull(unknown.id)))
        attempts.save(claimedUnknown.apply { markUnknown(now.plusSeconds(5), "TIMEOUT") })

        val recovered = attempts.claimRecoverable(
            now.plusSeconds(30),
            now.plusSeconds(90),
            10,
        )

        assertThat(recovered.map { it.id }).containsExactlyInAnyOrder(stale.id, unknown.id)
        assertThat(recovered).allSatisfy {
            assertThat(it.status).isEqualTo(AttemptStatus.PROCESSING)
            assertThat(it.claimGeneration).isEqualTo(2)
        }
        assertThat(attempts.existsUnsettledBySubscriptionId(root.subscriptionId)).isTrue()
    }

    @Test
    fun `복구 tick 은 id 순이 아니라 리스 끝·다음 조회 시각이 이른 시도부터 한 건씩 집는다`() {
        val now = Instant.now().plusSeconds(1)
        val ids = List(3) {
            val root = billing.root()
            requireNotNull(billing.attempt(billing.cycle(root), billing.method(root)).id)
        }.sorted()
        attempts.claimDue(now, now.plusSeconds(10), 10)
        listOf(ids[2] to now.plusSeconds(5), ids[0] to now.plusSeconds(20)).forEach { (id, nextAt) ->
            attempts.save(requireNotNull(attempts.findById(id)).apply { markUnknown(nextAt, "TIMEOUT") })
        }

        val order = List(3) {
            attempts.claimRecoverable(now.plusSeconds(30), now.plusSeconds(90), 1).single().id
        }

        assertThat(order).containsExactly(ids[2], ids[1], ids[0])
    }

    private fun insertAttempt(subscriptionId: String, cycleId: String, contractId: String, methodId: String) {
        jdbcTemplate.update(
            """
            INSERT INTO billing_payment_attempts
              (id, subscription_id, cycle_id, contract_id, provider, mode, merchant_id, payment_method_id, method_version,
               attempt_number, order_id, amount_krw, currency, order_name, status, charge_generation_snapshot,
               claim_generation, next_attempt_at, requires_manual_review, created_at, updated_at)
            VALUES (?, ?, ?, ?, 'FAKE', 'TEST', 'heymoa-fake', ?, 1, 1, ?, 9900, 'KRW', '월 구독', 'PENDING', 0,
                    0, now(), false, now(), now())
            """.trimIndent(),
            id13(),
            subscriptionId,
            cycleId,
            contractId,
            methodId,
            "order-${id13()}",
        )
    }
}
