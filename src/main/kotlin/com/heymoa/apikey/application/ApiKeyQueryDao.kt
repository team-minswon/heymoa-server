package com.heymoa.apikey.application

import com.heymoa.apikey.application.dto.ApiKeyListItem

enum class ApiKeyStatusFilter {
    ACTIVE,
    REVOKED,
    ALL,
}

interface ApiKeyQueryDao {
    fun findItemsByOrganizationId(organizationId: Long, status: ApiKeyStatusFilter, limit: Int): List<ApiKeyListItem>
}
