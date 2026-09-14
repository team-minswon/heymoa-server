package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventType
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 공용 아웃박스 표의 불변식 셋을 본다 — **미발행만 집힌다 · 유예 안쪽은 안 집힌다 ·
 * 두 인스턴스가 같은 행을 안 집는다.**
 *
 * 셋째가 이 표의 존재 이유다. 발행하는 손이 여러 대라 `SKIP LOCKED` 가 없으면 뒤에 온
 * 인스턴스가 앞의 트랜잭션을 기다리며 통째로 멈추거나, 잠금 없이 집으면 같은 메시지를
 * 두 번 보낸다.
 */
class OutboxEventRepositoryIT(
    private val repository: OutboxEventRepository,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private fun save(type: OutboxEventType = OutboxEventType.MEMBER_INVITED, aggregateId: String = "AGG0000000001") =
        requireNotNull(repository.save(OutboxEvent.of(type, aggregateId)).id)

    private val distantFuture: Instant get() = Instant.now().plusSeconds(3600)

    @Test
    fun `미발행 행만 집힌다`() {
        val pending = save()
        val published = save(aggregateId = "AGG0000000002")
        transactionTemplate.executeWithoutResult {
            repository.claimPending(distantFuture, 10).first { it.id == published }.markPublished(Instant.now())
        }

        val claimed = transactionTemplate.execute { repository.claimPending(distantFuture, 10) }!!

        assertThat(claimed.map { it.id }).containsExactly(pending)
    }

    @Test
    fun `유예 안쪽에 만들어진 행은 안 집힌다`() {
        save()

        val claimed = transactionTemplate.execute {
            repository.claimPending(Instant.now().minusSeconds(30), 10)
        }!!

        assertThat(claimed).isEmpty()
    }

    @Test
    fun `발행에 실패하면 시도 횟수만 오르고 미발행으로 남는다`() {
        val id = save()

        transactionTemplate.executeWithoutResult {
            repository.claimPending(distantFuture, 10).single().markFailed("SQS unavailable")
        }

        val again = transactionTemplate.execute { repository.claimPending(distantFuture, 10) }!!.single()
        assertThat(again.id).isEqualTo(id)
        assertThat(again.attempts).isEqualTo(1)
        assertThat(again.lastError).isEqualTo("SQS unavailable")
    }

    /**
     * 첫 트랜잭션이 행 하나를 집은 채로 붙들고 있는 동안 둘째가 집는다. `SKIP LOCKED` 가
     * 없으면 둘째는 **막혀서 기다리다 타임아웃**하거나 같은 행을 준다.
     */
    @Test
    fun `트랜잭션 밖에서 집으면 터진다`() {
        save()

        assertThatThrownBy { repository.claimPending(distantFuture, 10) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }

    @Test
    fun `동시에 집으면 같은 행을 두 번 안 준다`() {
        save(aggregateId = "AGG0000000001")
        save(aggregateId = "AGG0000000002")

        val firstClaimed = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit<List<String>> {
                transactionTemplate.execute {
                    val ids = repository.claimPending(distantFuture, 1).mapNotNull { it.id }
                    firstClaimed.countDown()
                    secondDone.await(5, TimeUnit.SECONDS)
                    ids
                }!!
            }
            firstClaimed.await(5, TimeUnit.SECONDS)
            val second = executor.submit<List<String>> {
                transactionTemplate.execute { repository.claimPending(distantFuture, 1).mapNotNull { it.id } }!!
                    .also { secondDone.countDown() }
            }

            assertThat(second.get(5, TimeUnit.SECONDS)).hasSize(1)
            assertThat(first.get(5, TimeUnit.SECONDS)).hasSize(1)
            assertThat(first.get()).isNotEqualTo(second.get())
        } finally {
            executor.shutdownNow()
        }
    }
}
