package com.realillust.apikey.application

import com.realillust.apikey.application.dto.ApiKeyCreateResult
import com.realillust.apikey.application.dto.ApiKeyCreatedByResult
import com.realillust.apikey.application.dto.ApiKeyListItem
import com.realillust.apikey.application.exception.ApiKeyNotFoundException
import com.realillust.apikey.domain.ApiKey
import com.realillust.apikey.domain.ApiKeyIdGenerator
import com.realillust.apikey.domain.ApiSecretGenerator
import com.realillust.apikey.domain.ApiSecretHasher
import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ApiKeyService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val userRepository: UserRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyQueryDao: ApiKeyQueryDao,
    private val apiKeyIdGenerator: ApiKeyIdGenerator,
    private val apiSecretGenerator: ApiSecretGenerator,
    private val apiSecretHasher: ApiSecretHasher,
) {

    @Transactional
    fun createApiKey(userId: Long, organizationPublicId: String, name: String?): ApiKeyCreateResult {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val secret = apiSecretGenerator.generate()
        val saved = apiKeyRepository.save(
            ApiKey.create(
                keyId = apiKeyIdGenerator.generate(),
                organizationId = organization.id,
                name = name,
                secretKeyHash = apiSecretHasher.hash(secret.value),
                secretSuffix = secret.suffix,
                createdByUserId = userId,
            ),
        )
        log.info(
            "api_key_created userId={} organizationId={} organizationPublicId={} keyId={}",
            userId,
            organization.id,
            organizationPublicId,
            saved.keyId,
        )

        return ApiKeyCreateResult(
            id = saved.keyId,
            name = saved.name,
            secretKey = secret.value,
            maskedKey = saved.maskedKey,
            status = saved.status,
            createdAt = saved.createdAt,
        )
    }

    @Transactional(readOnly = true)
    fun getApiKeys(
        userId: Long,
        organizationPublicId: String,
        status: ApiKeyStatusFilter,
        limit: Int,
    ): List<ApiKeyListItem> {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        return apiKeyQueryDao.findItemsByOrganizationId(
            organizationId = organization.id,
            status = status,
            limit = limit.coerceIn(1, 100),
        )
    }

    @Transactional
    fun updateApiKeyName(userId: Long, organizationPublicId: String, keyId: String, name: String?): ApiKeyListItem {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val apiKey = apiKeyRepository.findByKeyId(keyId)
            ?.takeIf { it.organizationId == organization.id }
            ?: throw ApiKeyNotFoundException()

        apiKey.rename(name)
        val saved = apiKeyRepository.save(apiKey)
        log.info(
            "api_key_name_updated userId={} organizationId={} organizationPublicId={} keyId={}",
            userId,
            organization.id,
            organizationPublicId,
            saved.keyId,
        )
        return saved.toListItem()
    }

    @Transactional
    fun revokeApiKey(userId: Long, organizationPublicId: String, keyId: String): ApiKeyListItem {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val apiKey = apiKeyRepository.findByKeyId(keyId)
            ?.takeIf { it.organizationId == organization.id }
            ?: throw ApiKeyNotFoundException()

        val wasAlreadyRevoked = apiKey.revokedAt != null
        apiKey.revoke()
        val saved = apiKeyRepository.save(apiKey)
        log.info(
            "api_key_revoked userId={} organizationId={} organizationPublicId={} keyId={} alreadyRevoked={}",
            userId,
            organization.id,
            organizationPublicId,
            saved.keyId,
            wasAlreadyRevoked,
        )
        return saved.toListItem()
    }

    private fun ApiKey.toListItem(): ApiKeyListItem {
        val createdByUser = userRepository.findById(createdByUserId)
        return ApiKeyListItem(
            id = keyId,
            name = name,
            maskedKey = maskedKey,
            status = status,
            createdAt = createdAt,
            lastUsedAt = lastUsedAt,
            createdBy = ApiKeyCreatedByResult(
                id = createdByUserId,
                name = createdByUser?.name,
            ),
        )
    }

    companion object {
        private val log = LoggerFactory.getLogger(ApiKeyService::class.java)
    }
}
