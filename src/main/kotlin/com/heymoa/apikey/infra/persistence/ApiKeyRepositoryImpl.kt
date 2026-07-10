package com.heymoa.apikey.infra.persistence

import com.heymoa.apikey.application.ApiKeyRepository
import com.heymoa.apikey.domain.ApiKey
import org.springframework.stereotype.Repository

@Repository
class ApiKeyRepositoryImpl(private val apiKeyJpaRepository: ApiKeyJpaRepository) : ApiKeyRepository {
    override fun save(apiKey: ApiKey): ApiKey = apiKeyJpaRepository.save(apiKey)

    override fun findByKeyId(keyId: String): ApiKey? = apiKeyJpaRepository.findByKeyId(keyId)

    override fun findActiveBySecretKeyHash(secretKeyHash: String): ApiKey? =
        apiKeyJpaRepository.findBySecretKeyHashAndRevokedAtIsNull(secretKeyHash)
}
