package com.realillust.apikey.infra.persistence

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.domain.ApiKey
import org.springframework.stereotype.Repository

@Repository
class ApiKeyRepositoryImpl(private val apiKeyJpaRepository: ApiKeyJpaRepository) : ApiKeyRepository {
    override fun save(apiKey: ApiKey): ApiKey = apiKeyJpaRepository.save(apiKey)

    override fun findByKeyId(keyId: String): ApiKey? = apiKeyJpaRepository.findByKeyId(keyId)

    override fun findActiveBySecretKeyHash(secretKeyHash: String): ApiKey? =
        apiKeyJpaRepository.findBySecretKeyHashAndRevokedAtIsNull(secretKeyHash)
}
