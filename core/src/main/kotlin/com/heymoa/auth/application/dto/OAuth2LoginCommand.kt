package com.heymoa.auth.application.dto

import com.heymoa.auth.domain.AccountProvider

data class OAuth2LoginCommand(
    val provider: AccountProvider,
    val providerAccountId: String,
    val email: String,
    val name: String,
    val image: String?,
    val ipAddress: String?,
    val userAgent: String?,
)
