package com.realillust.auth.application.dto

data class RefreshResult(
    val accessToken: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshToken: String,
    val refreshTokenMaxAgeSeconds: Long,
)
