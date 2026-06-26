package com.realillust.apikey.application

import com.realillust.apikey.application.dto.ApiKeyListItem

enum class ApiKeyStatusFilter {
    ACTIVE,
    REVOKED,
    ALL,
}

interface ApiKeyQueryDao {
    fun findItemsByOrganizationId(
        organizationId: Long,
        status: ApiKeyStatusFilter,
        limit: Int,
    ): List<ApiKeyListItem>
}
