package com.heymoa.apikey.application

import com.heymoa.apikey.application.dto.ApiKeyAuthenticationResult
import com.heymoa.apikey.application.exception.ApiKeyAuthenticationException
import com.heymoa.apikey.domain.ApiSecretHasher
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
