package com.realillust.idempotency.infra.persistence

import com.realillust.idempotency.domain.IdempotencyKey
import org.springframework.data.jpa.repository.JpaRepository

interface IdempotencyKeyJpaRepository : JpaRepository<IdempotencyKey, Long> {
    fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey?
}
