package com.heymoa.integration.application.dto

import com.fasterxml.jackson.annotation.JsonProperty

data class TokenResponse(
    @param:JsonProperty("access_token") val accessToken: String,
    @param:JsonProperty("refresh_token") val refreshToken: String? = null,
    @param:JsonProperty("expires_in") val expiresInSeconds: Long? = null,
    val scope: String? = null,
    @param:JsonProperty("token_type") val tokenType: String? = null,
)
