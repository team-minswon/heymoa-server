package com.realillust.apikey.application.dto

import java.time.Instant

data class ApiKeyCreatedByResult(
    val id: Long,
    val name: String?,
)

data class ApiKeyListItem(
    val id: String,
    val name: String,
    val maskedKey: String,
    val status: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val createdBy: ApiKeyCreatedByResult,
)
