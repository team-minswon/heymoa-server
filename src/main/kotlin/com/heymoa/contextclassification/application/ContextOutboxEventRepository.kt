package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.ContextOutboxEvent

interface ContextOutboxEventRepository {
    fun save(event: ContextOutboxEvent): ContextOutboxEvent

    fun claimPending(limit: Int): List<ContextOutboxEvent>
}
