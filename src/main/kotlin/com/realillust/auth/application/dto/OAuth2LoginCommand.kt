package com.realillust.auth.application.dto

data class OAuth2LoginCommand(
    val providerAccountId: String,
    val email: String,
    val name: String,
    val image: String?,
    val emailVerified: Boolean,
    val ipAddress: String?,
    val userAgent: String?,
)
