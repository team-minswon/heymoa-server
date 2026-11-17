package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import com.heymoa.shared.infra.AgentOAuthProperties
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.OAuth2RefreshToken
import org.springframework.security.oauth2.core.OAuth2Token
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenContext
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator
import java.time.Clock

/**
 * 불투명 토큰만 만듭니다. 공개 클라이언트에도 refresh 를 줍니다. SAS 기본 생성기는 공개 클라이언트에 null 을 돌려줍니다.
 * 등록 클라이언트의 토큰 설정을 보지 않습니다. 자체 등록 기본값이 JWT·5분인데 서명 키를 두지 않아 그대로면 발급이 실패합니다.
 */
class AgentOAuthTokenGenerator(
    private val tokenCodec: AgentTokenCodec,
    private val properties: AgentOAuthProperties,
    private val clock: Clock,
) : OAuth2TokenGenerator<OAuth2Token> {
    override fun generate(context: OAuth2TokenContext): OAuth2Token? {
        val issuedAt = clock.instant()
        return when (context.tokenType) {
            OAuth2TokenType.ACCESS_TOKEN -> OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                tokenCodec.oauthAccessToken(),
                issuedAt,
                issuedAt.plus(properties.accessTokenTtl),
                context.authorizedScopes,
            )

            OAuth2TokenType.REFRESH_TOKEN ->
                OAuth2RefreshToken(tokenCodec.oauthRefreshToken(), issuedAt, issuedAt.plus(properties.refreshTokenTtl))

            else -> null
        }
    }
}
