package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

interface OutboxDispatcher {
    val eventType: String

    fun dispatch(event: OutboxEvent)
}
