package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextOutboxEventRepository
import com.heymoa.contextclassification.domain.ContextOutboxEvent
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Repository

@Repository
class ContextOutboxEventRepositoryImpl(private val jpaRepository: ContextOutboxEventJpaRepository) :
    ContextOutboxEventRepository {
    override fun save(event: ContextOutboxEvent): ContextOutboxEvent = jpaRepository.save(event)

    override fun claimPending(limit: Int): List<ContextOutboxEvent> = jpaRepository.findPending(Pageable.ofSize(limit))
}
