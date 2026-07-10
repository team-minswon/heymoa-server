package com.heymoa.idempotency.application

import com.heymoa.idempotency.domain.IdempotencyKey

interface IdempotencyKeyRepository {
    fun save(key: IdempotencyKey): IdempotencyKey

    fun findByScopedKey(organizationId: Long, apiKeyId: Long, idempotencyKey: String): IdempotencyKey?
}
