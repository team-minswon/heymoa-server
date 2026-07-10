package com.heymoa.auth.presentation.api.dto

import com.heymoa.auth.application.dto.LoginResult
import com.heymoa.auth.application.dto.RefreshResult

data class AuthTokenResponse(
    val accessToken: String,
    val tokenType: String = "Bearer",
    val expiresIn: Long,
    val user: AuthUserResponse? = null,
)

fun LoginResult.toResponse(): AuthTokenResponse = AuthTokenResponse(
    accessToken = accessToken,
    expiresIn = accessTokenExpiresInSeconds,
    user = user.toResponse(),
)

fun RefreshResult.toResponse(): AuthTokenResponse = AuthTokenResponse(
    accessToken = accessToken,
    expiresIn = accessTokenExpiresInSeconds,
)
