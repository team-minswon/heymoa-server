package com.realillust.common.presentation.api.security

data class ApiKeyPrincipal(val organizationId: Long, val apiKeyId: Long, val keyId: String)
