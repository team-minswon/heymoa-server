package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 공용 아웃박스 표의 불변식 넷을 본다 -- **차례가 된 것만 집힌다 · 실패하면 뒤로 밀린다 ·
 * 상한을 넘기면 격리된다 · 두 인스턴스가 같은 행을 안 집는다.**
 *
 * 마지막이 이 표의 존재 이유다. 발행하는 손이 여러 대라 `SKIP LOCKED` 가 없으면 뒤에 온
 * 인스턴스가 앞의 트랜잭션을 기다리며 멈추거나, 잠금 없이 집으면 같은 메시지를 두 번 보낸다.
 */
class OutboxEventRepositoryIT(
    private val repository: OutboxEventRepository,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private fun save(
        aggregateId: String = "AGG0000000001",
        type: String = "TEST_EVENT",
        now: Instant = Instant.now(),
    ) = requireNotNull(
        repository.save(OutboxEvent.of(type, aggregateId, payload = mapOf("id" to aggregateId), now = now)).id,
    )

    private fun <T> inTx(block: () -> T): T = transactionTemplate.execute { block() }!!

    @Test
    fun `보낸 것은 다시 안 집힌다`() {
        val pending = save()
        val published = save("AGG0000000002")
        inTx {
            repository.claimPending(Instant.now(), 10).first { it.id == published }
                .apply { markPublished(Instant.now()) }
                .let(repository::save)
        }

        val claimed = inTx { repository.claimPending(Instant.now(), 10) }

        assertThat(claimed.map { it.id }).containsExactly(pending)
    }

    @Test
    fun `실패하면 시도만 오르고 다음 차례로 밀린다`() {
        val id = save()
        val now = Instant.now()

        inTx {
            repository.claimPending(now, 10).single().apply { markFailed("SqsUnavailable", now) }.let(repository::save)
        }

        assertThat(inTx { repository.claimPending(now, 10) }).isEmpty()

        val later = inTx { repository.claimPending(now.plusSeconds(60), 10) }.single()
        assertThat(later.id).isEqualTo(id)
        assertThat(later.retryCount).isEqualTo(1)
        assertThat(later.lastError).isEqualTo("SqsUnavailable")
        assertThat(later.status).isEqualTo(OutboxEventStatus.PENDING)
    }

    /** 상한을 넘긴 행은 사람이 되돌리기 전까지 안 집힌다 -- 이 표의 DLQ 다. */
    @Test
    fun `상한을 넘기면 격리되고 더는 안 집힌다`() {
        save()
        var now = Instant.now()
        repeat(OutboxEvent.MAX_RETRY) {
            now = now.plusSeconds(3600)
            inTx { repository.claimPending(now, 10).single().apply { markFailed("Boom", now) }.let(repository::save) }
        }

        val far = now.plusSeconds(86_400)
        assertThat(inTx { repository.claimPending(far, 10) }).isEmpty()
    }

    @Test
    fun `FAILED 현재 행만 종류별로 집계하고 재시도 실패와 발행 완료는 제외한다`() {
        val now = Instant.now()
        assertThat(repository.countFailedByEventType()).isEmpty()
        val first = save(type = "FAILED_A", now = now)
        val second = save(type = "FAILED_A", now = now)
        val other = save(type = "FAILED_B", now = now)
        val retrying = save(type = "FAILED_A", now = now)
        val published = save(type = "FAILED_A", now = now)
        inTx {
            repository.claimPending(now, 10).forEach { event ->
                when (event.id) {
                    first, second, other -> repeat(OutboxEvent.MAX_RETRY) { event.markFailed("Boom", now) }
                    retrying -> event.markFailed("Boom", now)
                    published -> event.markPublished(now)
                }
                repository.save(event)
            }
        }
        assertThat(repository.countFailedByEventType()).containsExactlyInAnyOrderEntriesOf(
            mapOf("FAILED_A" to 2L, "FAILED_B" to 1L),
        )
    }

    /**
     * 백오프가 끝난 행은 **그 사이 들어온 신규 행보다 먼저** 집힌다. `nextAttemptAt` 이 정렬
     * 키라, 만들 때 넣는 값이 실제 시각이 아니면 신규가 늘 앞에 서서 밀린 행이 굶는다.
     */
    @Test
    fun `밀린 행이 나중에 들어온 신규 행에 안 밀린다`() {
        val t0 = Instant.now()
        val failed = save(now = t0)
        inTx { repository.claimPending(t0, 10).single().apply { markFailed("Boom", t0) }.let(repository::save) }
        val fresh = save("AGG0000000002", now = t0.plusSeconds(60))

        val claimed = inTx { repository.claimPending(t0.plusSeconds(120), 10) }

        assertThat(claimed.map { it.id }).containsExactly(failed, fresh)
    }

    @Test
    fun `트랜잭션 밖에서 집으면 터진다`() {
        save()

        assertThatThrownBy { repository.claimPending(Instant.now(), 10) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }

    /**
     * 첫 트랜잭션이 행 하나를 집은 채로 붙들고 있는 동안 둘째가 집는다. `SKIP LOCKED` 가
     * 없으면 둘째는 **막혀서 기다리다 타임아웃**하거나 같은 행을 준다.
     */
    @Test
    fun `밀린 행 중 가장 오래된 것이 밀리기 시작한 시각을 주고 나간 행은 뺀다`() {
        assertThat(repository.findOldestOverdueSince(Instant.now())).isNull()
        val first = save("AGG0000000001")
        val second = save("AGG0000000002")
        val secondDueAt = inTx { repository.claimPendingById(second, Instant.now())!!.nextAttemptAt }

        inTx {
            repository.claimPendingById(first, Instant.now())!!.apply { markPublished(Instant.now()) }
                .let(repository::save)
        }

        // 나간 행은 빠진다 -- 남은 것이 나갈 수 있게 된 시각이다
        assertThat(repository.findOldestOverdueSince(Instant.now())).isEqualTo(secondDueAt)

        inTx {
            repository.claimPendingById(second, Instant.now())!!.apply { markPublished(Instant.now()) }
                .let(repository::save)
        }
        assertThat(repository.findOldestOverdueSince(Instant.now())).isNull()
    }

    // 정리 행은 lease 만료 뒤에 한 번 더 지우려고 미뤄서 쓴다. 생성 시각으로 재면 회의가 끝날 때마다 20분짜리 정체가 찍힌다
    @Test
    fun `일부러 미뤄 둔 행은 나갈 시각이 올 때까지 밀린 것으로 세지 않는다`() {
        val id = save("AGG0000000003")
        val dueAt = Instant.now().plusSeconds(1200).truncatedTo(ChronoUnit.MICROS)
        inTx {
            repository.claimPendingById(id, Instant.now())!!.apply { deferUntil(dueAt) }.let(repository::save)
        }

        assertThat(repository.findOldestOverdueSince(Instant.now())).isNull()
        // 나갈 시각이 지나면 그 시각부터 밀린 것이다
        assertThat(repository.findOldestOverdueSince(dueAt.plusSeconds(30))).isEqualTo(dueAt)
    }

    // 실패해 백오프 중인 행은 다음 시도 시각이 미래여도 밀린 것이다 -- 안 나간 것은 안 나간 것이다
    @Test
    fun `한 번이라도 실패한 행은 백오프 중이어도 생성 시각부터 밀린 것으로 센다`() {
        val id = save("AGG0000000004")
        val createdAt = inTx {
            val event = repository.claimPendingById(id, Instant.now())!!
            repository.save(event.apply { markFailed("TestException", Instant.now()) })
            event.createdAt
        }

        assertThat(repository.findOldestOverdueSince(Instant.now())).isEqualTo(createdAt)
    }

    @Test
    fun `동시에 집으면 같은 행을 두 번 안 준다`() {
        save("AGG0000000001")
        save("AGG0000000002")

        val firstClaimed = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit<List<Long>> {
                inTx {
                    val ids = repository.claimPending(Instant.now(), 1).mapNotNull { it.id }
                    firstClaimed.countDown()
                    secondDone.await(5, TimeUnit.SECONDS)
                    ids
                }
            }
            firstClaimed.await(5, TimeUnit.SECONDS)
            val second = executor.submit<List<Long>> {
                inTx { repository.claimPending(Instant.now(), 1).mapNotNull { it.id } }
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
