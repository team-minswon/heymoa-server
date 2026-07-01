package com.realillust.idempotency.infra.persistence

import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.idempotency.domain.IdempotencyKey
import org.springframework.stereotype.Repository

@Repository
class IdempotencyKeyRepositoryImpl(
    private val jpaRepository: IdempotencyKeyJpaRepository,
) : IdempotencyKeyRepository {
    override fun save(key: IdempotencyKey): IdempotencyKey = jpaRepository.saveAndFlush(key)

    override fun findByScopedKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey? = jpaRepository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId = organizationId,
        apiKeyId = apiKeyId,
        idempotencyKey = idempotencyKey,
    )
}
