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
 * 외부 에이전트 OAuth 의 토큰 생성기(APP-886·887). 불투명 값만 만든다.
 *
 * - access 토큰: `hmo_`, 수명 [AgentOAuthProperties.accessTokenTtl]
 * - refresh 토큰: `hmr_`, 수명 [AgentOAuthProperties.refreshTokenTtl](위임 유휴 만료와 같은 90일). 공개 클라이언트에도
 *   준다 — SAS 기본 생성기는 공개 클라이언트에 null 을 돌려줘 Claude Code·Codex 가 한 시간마다 다시 허락해야 한다
 * - **등록 클라이언트의 토큰 설정을 보지 않는다.** 자체 등록의 기본값은 JWT(SELF_CONTAINED)·5분인데 서명 키를 두지 않아
 *   그대로면 발급이 실패한다. 885 기간에 등록된 클라이언트도 같은 토큰을 받는다
 * - 인가 코드는 이 생성기가 아니라 SAS 동의 처리의 기본 생성기가 만든다(5분)
 *
 * 시각은 [Clock] 으로 잰다 — `/mcp` 와 갱신이 만료를 같은 시계로 본다.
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
