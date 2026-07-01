package com.realillust.apikey.application

import com.realillust.apikey.application.dto.ApiKeyAuthenticationResult
import com.realillust.apikey.application.exception.ApiKeyAuthenticationException
import com.realillust.apikey.domain.ApiSecretHasher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class ApiKeyAuthenticator(
    private val apiKeyRepository: ApiKeyRepository,
    private val apiSecretHasher: ApiSecretHasher,
) {

    @Transactional
    fun authenticate(secretKey: String): ApiKeyAuthenticationResult {
        if (!secretKey.startsWith("sk_live_")) {
            throw ApiKeyAuthenticationException()
        }

        val apiKey = apiKeyRepository.findActiveBySecretKeyHash(apiSecretHasher.hash(secretKey))
            ?: throw ApiKeyAuthenticationException()

        apiKey.updateLastUsedAt()
        apiKeyRepository.save(apiKey)

        return ApiKeyAuthenticationResult(
            organizationId = apiKey.organizationId,
            apiKeyId = apiKey.id,
            keyId = apiKey.keyId,
        )
    }
}
