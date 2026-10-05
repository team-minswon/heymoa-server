package com.heymoa.auth.presentation.api.dto

import jakarta.validation.constraints.Pattern

data class DesktopLoginStartRequest(
    @field:Pattern(regexp = "[A-Za-z0-9_-]{32,128}") val state: String,
    @field:Pattern(regexp = "[A-Za-z0-9_-]{43}") val codeChallenge: String,
)
data class DesktopLoginExchangeRequest(
    @field:Pattern(regexp = "[A-Za-z0-9_-]{43}") val code: String,
    @field:Pattern(regexp = "[A-Za-z0-9_-]{32,128}") val state: String,
    @field:Pattern(regexp = "[A-Za-z0-9._~-]{43,128}") val codeVerifier: String,
)
data class DesktopConnectionTicketRequest(@field:Pattern(regexp = "[A-Za-z0-9_-]{32,128}") val state: String)
data class DesktopAuthorizeResponse(val authorizeUrl: String)
