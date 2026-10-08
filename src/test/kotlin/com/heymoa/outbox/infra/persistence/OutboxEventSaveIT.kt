package com.heymoa.outbox.infra.persistence

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.application.OutboxEventSaved
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/** 아웃박스 모델 ↔ 엔티티 저장 규약(APP-948)을 지킨다. 새 Spring 컨텍스트를 띄우지 않는다. */
@RecordApplicationEvents
class OutboxEventSaveIT(private val repository: OutboxEventRepository, private val tx: TransactionTemplate) :
    AbstractIntegrationTest() {
    @Autowired
    private lateinit var events: ApplicationEvents

    private val now = Instant.now()

    private fun unsaved() = OutboxEvent.of("TEST_EVENT", "AGG0000000001", "G1", mapOf("id" to "1"), now)

    @Test
    fun `저장하면 일련 식별자와 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val event = unsaved()

        val saved = repository.save(event)

        assertThat(event.id).isNull()
        assertThat(saved.id).isNotNull()
        assertThat(saved.createdAt).isNotNull()
        assertThat(saved.status).isEqualTo(OutboxEventStatus.PENDING)
        assertThat(saved.payload).isEqualTo(mapOf("id" to "1"))
        assertThat(saved.groupKey).isEqualTo("G1")
    }

    @Test
    fun `새 행만 저장 알림을 내고 집은 행의 표시를 저장할 때는 내지 않는다`() {
        val saved = repository.save(unsaved())
        assertThat(events.stream(OutboxEventSaved::class.java).count()).isEqualTo(1L)

        tx.executeWithoutResult {
            val claimed = repository.claimPending(now, 10).single()
            repository.save(claimed.apply { markPublished(now) })
        }

        assertThat(events.stream(OutboxEventSaved::class.java).count()).isEqualTo(1L)
        assertThat(repository.findOldestPendingCreatedAt()).isNull()
        assertThat(saved.id).isNotNull()
    }

    @Test
    fun `집은 행의 표시는 저장해야 반영된다`() {
        repository.save(unsaved())

        tx.executeWithoutResult { repository.claimPending(now, 10).single().markFailed("Boom", now) }
        assertThat(tx.execute { repository.claimPending(now.plusSeconds(3600), 10).single().retryCount }).isZero()

        tx.executeWithoutResult {
            repository.save(repository.claimPending(now, 10).single().apply { markFailed("Boom", now) })
        }
        assertThat(tx.execute { repository.claimPending(now.plusSeconds(3600), 10).single().retryCount }).isEqualTo(1)
    }
}
