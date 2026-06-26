package com.realillust.apikey.application

import com.realillust.apikey.application.dto.ApiKeyCreateResult
import com.realillust.apikey.application.dto.ApiKeyCreatedByResult
import com.realillust.apikey.application.dto.ApiKeyListItem
import com.realillust.apikey.application.exception.ApiKeyInvalidNameException
import com.realillust.apikey.application.exception.ApiKeyNotFoundException
import com.realillust.apikey.domain.ApiKey
import com.realillust.apikey.domain.ApiKeyIdGenerator
import com.realillust.apikey.domain.ApiSecretGenerator
import com.realillust.apikey.domain.ApiSecretHasher
import com.realillust.organization.application.OrganizationService
import com.realillust.user.application.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ApiKeyService(
    private val organizationService: OrganizationService,
    private val userRepository: UserRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyQueryDao: ApiKeyQueryDao,
    private val apiKeyIdGenerator: ApiKeyIdGenerator,
    private val apiSecretGenerator: ApiSecretGenerator,
    private val apiSecretHasher: ApiSecretHasher,
) {

    @Transactional
    fun create(userId: Long, organizationPublicId: String, name: String?): ApiKeyCreateResult {
        val organization = organizationService.requireOwner(userId, organizationPublicId)
        val normalizedName = normalizeName(name)
        val secret = apiSecretGenerator.generate()
        val saved = apiKeyRepository.save(
            ApiKey(
                keyId = apiKeyIdGenerator.generate(),
                organizationId = organization.id,
                name = normalizedName,
                secretKeyHash = apiSecretHasher.hash(secret.value),
                secretSuffix = secret.suffix,
                createdByUserId = userId,
            ),
        )

        return ApiKeyCreateResult(
            id = saved.keyId,
            name = saved.name,
            secretKey = secret.value,
            maskedKey = saved.maskedKey(),
            status = saved.status(),
            createdAt = saved.createdAt,
        )
    }

    @Transactional(readOnly = true)
    fun list(
        userId: Long,
        organizationPublicId: String,
        status: ApiKeyStatusFilter,
        limit: Int,
    ): List<ApiKeyListItem> {
        val organization = organizationService.requireOwner(userId, organizationPublicId)
        return apiKeyQueryDao.findItemsByOrganizationId(
            organizationId = organization.id,
            status = status,
            limit = limit.coerceIn(1, 100),
        )
    }

    @Transactional
    fun updateName(userId: Long, organizationPublicId: String, keyId: String, name: String?): ApiKeyListItem {
        val organization = organizationService.requireOwner(userId, organizationPublicId)
        val apiKey = apiKeyRepository.findByKeyId(keyId)
            ?.takeIf { it.organizationId == organization.id }
            ?: throw ApiKeyNotFoundException()

        apiKey.name = normalizeName(name)
        return apiKeyRepository.save(apiKey).toListItem()
    }

    @Transactional
    fun revoke(userId: Long, organizationPublicId: String, keyId: String): ApiKeyListItem {
        val organization = organizationService.requireOwner(userId, organizationPublicId)
        val apiKey = apiKeyRepository.findByKeyId(keyId)
            ?.takeIf { it.organizationId == organization.id }
            ?: throw ApiKeyNotFoundException()

        apiKey.revoke()
        return apiKeyRepository.save(apiKey).toListItem()
    }

    fun normalizeName(name: String?): String {
        val normalized = name?.trim().takeUnless { it.isNullOrBlank() } ?: "Untitled key"
        if (normalized.length > 255) {
            throw ApiKeyInvalidNameException()
        }
        return normalized
    }

    private fun ApiKey.toListItem(): ApiKeyListItem {
        val createdByUser = userRepository.findById(createdByUserId)
        return ApiKeyListItem(
            id = keyId,
            name = name,
            maskedKey = maskedKey(),
            status = status(),
            createdAt = createdAt,
            lastUsedAt = lastUsedAt,
            createdBy = ApiKeyCreatedByResult(
                id = createdByUserId,
                name = createdByUser?.name,
            ),
        )
    }

    private fun ApiKey.maskedKey(): String = "sk_live_...$secretSuffix"

    private fun ApiKey.status(): String = if (revokedAt == null) "ACTIVE" else "REVOKED"
}
