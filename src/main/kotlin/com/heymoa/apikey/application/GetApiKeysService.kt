package com.heymoa.apikey.application

import com.heymoa.apikey.application.dto.ApiKeyListItem
import com.heymoa.organization.application.OrganizationAccessHandler
import com.heymoa.user.application.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetApiKeysService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val apiKeyQueryDao: ApiKeyQueryDao,
    private val apiKeyRepository: ApiKeyRepository,
    private val userRepository: UserRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        status: ApiKeyStatusFilter,
        limit: Int,
    ): List<ApiKeyListItem> {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val items = apiKeyQueryDao.findItemsByOrganizationId(
            organizationId = organization.id,
            status = status,
            limit = limit.coerceIn(1, 100),
        )

        return items
    }
}
