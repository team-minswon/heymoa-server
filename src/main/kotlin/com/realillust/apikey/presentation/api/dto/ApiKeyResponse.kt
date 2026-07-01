package com.realillust.apikey.presentation.api.dto

import com.realillust.apikey.application.dto.ApiKeyCreatedByResult
import com.realillust.apikey.application.dto.ApiKeyListItem
import java.time.Instant

data class ApiKeyListResponse(val items: List<ApiKeyResponse>)

data class ApiKeyResponse(
    val id: String,
    val name: String,
    val maskedKey: String,
    val status: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val createdBy: ApiKeyCreatedByResponse,
)

data class ApiKeyCreatedByResponse(val id: Long, val name: String?)

fun ApiKeyListItem.toResponse(): ApiKeyResponse = ApiKeyResponse(
    id = id,
    name = name,
    maskedKey = maskedKey,
    status = status,
    createdAt = createdAt,
    lastUsedAt = lastUsedAt,
    createdBy = createdBy.toResponse(),
)

private fun ApiKeyCreatedByResult.toResponse(): ApiKeyCreatedByResponse = ApiKeyCreatedByResponse(
    id = id,
    name = name,
)
