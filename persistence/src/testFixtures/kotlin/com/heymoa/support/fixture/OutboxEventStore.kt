package com.heymoa.support.fixture

import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class OutboxEventStore(private val outboxEventJpaRepository: OutboxEventJpaRepository) {
    fun findAll(): List<OutboxEvent> = outboxEventJpaRepository.findAll().map { it.toDomain() }

    fun findById(id: Long): Optional<OutboxEvent> = outboxEventJpaRepository.findById(id).map { it.toDomain() }

    fun count(): Long = outboxEventJpaRepository.count()
}
