package com.realillust.apikey.application.dto

import com.realillust.apikey.domain.ApiKey
import com.realillust.user.domain.User
import java.time.Instant

data class ApiKeyCreatedByResult(val id: Long, val name: String?)

data class ApiKeyListItem(
    val id: String,
    val name: String,
    val maskedKey: String,
    val status: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val createdBy: ApiKeyCreatedByResult,
) {
    companion object {
        fun from(apiKey: ApiKey, createdByUser: User?): ApiKeyListItem = ApiKeyListItem(
            id = apiKey.keyId,
            name = apiKey.name,
            maskedKey = apiKey.maskedKey,
            status = apiKey.status,
            createdAt = apiKey.createdAt,
            lastUsedAt = apiKey.lastUsedAt,
            createdBy = ApiKeyCreatedByResult(
                id = apiKey.createdByUserId,
                name = createdByUser?.name,
            ),
        )
    }
}
