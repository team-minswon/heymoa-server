package com.heymoa.auth.application.dto

import com.heymoa.auth.domain.AccountProvider
import com.heymoa.shared.domain.Language

data class OAuth2LoginCommand(
    val provider: AccountProvider,
    val providerAccountId: String,
    val email: String,
    val name: String,
    val image: String?,
    val ipAddress: String?,
    val userAgent: String?,
    val language: Language? = null,
)
