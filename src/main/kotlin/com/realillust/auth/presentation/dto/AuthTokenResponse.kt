package com.realillust.auth.presentation.dto

import com.realillust.auth.application.dto.LoginResult
import com.realillust.auth.application.dto.RefreshResult

data class AuthTokenResponse(
    val accessToken: String,
    val tokenType: String = "Bearer",
    val expiresIn: Long,
    val user: AuthUserResponse? = null,
)

fun LoginResult.toResponse(): AuthTokenResponse {
    return AuthTokenResponse(
        accessToken = accessToken,
        expiresIn = accessTokenExpiresInSeconds,
        user = user.toResponse(),
    )
}

fun RefreshResult.toResponse(): AuthTokenResponse {
    return AuthTokenResponse(
        accessToken = accessToken,
        expiresIn = accessTokenExpiresInSeconds,
    )
}
