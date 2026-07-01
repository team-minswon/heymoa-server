package com.realillust.apikey.application

import com.realillust.apikey.application.dto.ApiKeyListItem
import com.realillust.apikey.application.exception.ApiKeyNotFoundException
import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RevokeApiKeyService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val apiKeyRepository: ApiKeyRepository,
    private val userRepository: UserRepository,
) {
    @Transactional
    operator fun invoke(userId: Long, organizationPublicId: String, keyId: String): ApiKeyListItem {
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
            "API 키 폐기 완료 userId={} organizationId={} organizationPublicId={} keyId={} alreadyRevoked={}",
            userId,
            organization.id,
            organizationPublicId,
            saved.keyId,
            wasAlreadyRevoked,
        )

        val createdByUser = userRepository.findById(saved.createdByUserId)
        return ApiKeyListItem.from(saved, createdByUser)
    }

    companion object {
        private val log = LoggerFactory.getLogger(RevokeApiKeyService::class.java)
    }
}
