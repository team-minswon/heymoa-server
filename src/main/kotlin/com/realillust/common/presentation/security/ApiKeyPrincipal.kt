package com.realillust.common.presentation.security

data class ApiKeyPrincipal(
    val organizationId: Long,
    val apiKeyId: Long,
    val keyId: String,
)
