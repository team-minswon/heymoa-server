package com.heymoa.outbox.domain

enum class OutboxEventStatus {
    PENDING,

    PUBLISHED,

    FAILED,
}
