package com.realillust.apikey.application

import com.realillust.apikey.application.dto.ApiKeyCreateResult
import com.realillust.apikey.domain.ApiKey
import com.realillust.apikey.domain.ApiKeyIdGenerator
import com.realillust.apikey.domain.ApiSecretGenerator
import com.realillust.apikey.domain.ApiSecretHasher
import com.realillust.organization.application.OrganizationAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateApiKeyService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyIdGenerator: ApiKeyIdGenerator,
    private val apiSecretGenerator: ApiSecretGenerator,
    private val apiSecretHasher: ApiSecretHasher,
) {
    @Transactional
    operator fun invoke(userId: Long, organizationPublicId: String, name: String?): ApiKeyCreateResult {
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
            "API 키 생성 완료 userId={} organizationId={} organizationPublicId={} keyId={}",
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

    companion object {
        private val log = LoggerFactory.getLogger(CreateApiKeyService::class.java)
    }
}
