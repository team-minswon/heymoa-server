package com.heymoa.integration.application

import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.shared.domain.ToolProvider

interface OAuthTokenPort {
    fun exchangeAuthorizationCode(provider: ToolProvider, code: String): TokenResponse

    fun refreshAccessToken(provider: ToolProvider, refreshToken: String): TokenResponse
}
