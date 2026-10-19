package com.heymoa.auth.application.dto

data class OAuth2LoginResult(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val newUser: Boolean = false,
)
