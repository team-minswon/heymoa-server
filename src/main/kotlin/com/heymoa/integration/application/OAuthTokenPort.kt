package com.heymoa.integration.application

import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.shared.domain.ToolProvider

/** provider 의 OAuth2 token endpoint 를 부르는 외부 호출. 구현은 infra 의 `OAuthTokenClient` 다. */
interface OAuthTokenPort {
    fun exchangeAuthorizationCode(provider: ToolProvider, code: String): TokenResponse

    fun refreshAccessToken(provider: ToolProvider, refreshToken: String): TokenResponse
}
