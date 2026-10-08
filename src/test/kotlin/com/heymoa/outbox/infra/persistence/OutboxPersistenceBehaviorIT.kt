package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * APP-975. 아웃박스의 `id` 로 집는 길(`claimPendingById`, kick 이 쓴다)이 지키는 영속 동작을 고정한다.
 * 목록으로 집는 길(`claimPending`)은 `OutboxEventRepositoryIT` 가 이미 지킨다.
 * 동작별로 어느 시험이 지키는지는 `docs/issues/APP-975-persistence-behavior-tests/plan.md` 의 표에 있다.
 */
class OutboxPersistenceBehaviorIT(
    private val repository: OutboxEventRepository,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private fun save(now: Instant = Instant.now()): Long = requireNotNull(
        repository.save(OutboxEvent.of("TEST_EVENT", "AGG0000000001", payload = mapOf("id" to "1"), now = now)).id,
    )

    /** 남이 쥔 행을 `id` 로 집으면 기다리지 않고 `null` 이다. `SKIP LOCKED` 가 없으면 쥔 쪽이 커밋할 때까지 막힌다. */
    @Test
    fun `남이 쥔 행은 id 로 집어도 기다리지 않고 건너뛴다`() {
        val id = save()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val seen = transactionTemplate.execute {
                check(repository.claimPending(Instant.now(), 10).single().id == id)
                executor.submit<OutboxEvent?> {
                    transactionTemplate.execute { repository.claimPendingById(id, Instant.now()) }
                }.get(5, TimeUnit.SECONDS)
            }

            assertThat(seen).isNull()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `트랜잭션 밖에서 id 로 집으면 터진다`() {
        val id = save()

        assertThatThrownBy { repository.claimPendingById(id, Instant.now()) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }

    /** `claimPending` 과 같은 조건이어야 kick 이 나간 행이나 미룬 행을 다시 보내지 않는다. */
    @Test
    fun `나간 행과 미룬 행과 없는 행은 id 로도 안 집힌다`() {
        val now = Instant.now()
        val published = save(now)
        val deferred = save(now.plusSeconds(3600))
        transactionTemplate.executeWithoutResult {
            repository.claimPendingById(published, now)!!.apply { markPublished(now) }.let(repository::save)
        }

        transactionTemplate.executeWithoutResult {
            assertThat(repository.claimPendingById(published, now)).isNull()
            assertThat(repository.claimPendingById(deferred, now)).isNull()
            assertThat(repository.claimPendingById(Long.MAX_VALUE, now)).isNull()
            assertThat(repository.claimPendingById(deferred, now.plusSeconds(3601))?.id).isEqualTo(deferred)
        }
    }
}
