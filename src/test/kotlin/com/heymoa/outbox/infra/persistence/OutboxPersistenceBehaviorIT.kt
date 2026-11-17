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

class OutboxPersistenceBehaviorIT(
    private val repository: OutboxEventRepository,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private fun save(now: Instant = Instant.now()): Long = requireNotNull(
        repository.save(OutboxEvent.of("TEST_EVENT", "AGG0000000001", payload = mapOf("id" to "1"), now = now)).id,
    )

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
