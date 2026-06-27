package com.realillust.apikey.infra.persistence

import com.realillust.apikey.domain.ApiKey
import org.springframework.data.jpa.repository.JpaRepository

interface ApiKeyJpaRepository : JpaRepository<ApiKey, Long> {
    fun findByKeyId(keyId: String): ApiKey?
    fun findBySecretKeyHashAndRevokedAtIsNull(secretKeyHash: String): ApiKey?
}
