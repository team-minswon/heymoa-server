package com.realillust.auth.application.dto

data class LoginResult(
    val accessToken: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshToken: String,
    val refreshTokenMaxAgeSeconds: Long,
    val user: AuthenticatedUserResult,
)
