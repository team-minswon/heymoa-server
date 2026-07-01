package com.realillust.idempotency.application

import com.realillust.idempotency.domain.IdempotencyKey

interface IdempotencyKeyRepository {
    fun save(key: IdempotencyKey): IdempotencyKey

    fun findByScopedKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey?
}
