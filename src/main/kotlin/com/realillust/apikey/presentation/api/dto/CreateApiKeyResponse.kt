package com.realillust.apikey.presentation.api.dto

import com.realillust.apikey.application.dto.ApiKeyCreateResult
import java.time.Instant

data class CreateApiKeyResponse(
    val id: String,
    val name: String,
    val secretKey: String,
    val maskedKey: String,
    val status: String,
    val createdAt: Instant,
)

fun ApiKeyCreateResult.toResponse(): CreateApiKeyResponse = CreateApiKeyResponse(
    id = id,
    name = name,
    secretKey = secretKey,
    maskedKey = maskedKey,
    status = status,
    createdAt = createdAt,
)
