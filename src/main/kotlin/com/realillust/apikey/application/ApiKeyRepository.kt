package com.realillust.apikey.application

import com.realillust.apikey.domain.ApiKey

interface ApiKeyRepository {
    fun save(apiKey: ApiKey): ApiKey
    fun findByKeyId(keyId: String): ApiKey?
    fun findActiveBySecretKeyHash(secretKeyHash: String): ApiKey?
}
