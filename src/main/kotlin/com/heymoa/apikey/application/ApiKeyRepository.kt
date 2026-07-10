package com.heymoa.apikey.application

import com.heymoa.apikey.domain.ApiKey

interface ApiKeyRepository {
    fun save(apiKey: ApiKey): ApiKey
    fun findByKeyId(keyId: String): ApiKey?
    fun findActiveBySecretKeyHash(secretKeyHash: String): ApiKey?
}
