package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.OAuth2Token
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenContext
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator
import java.time.Clock

/**
 * 외부 에이전트 OAuth 의 토큰 생성기(APP-886). access 토큰만 만든다 — `hmo_` 로 시작하는 불투명 값이고 수명은
 * [AgentOAuthProperties.accessTokenTtl] 이다.
 *
 * - **등록 클라이언트의 토큰 설정을 보지 않는다.** 자체 등록의 기본값은 JWT(SELF_CONTAINED)·5분인데 서명 키를 두지 않아
 *   그대로면 발급이 실패한다. 885 기간에 등록된 클라이언트도 같은 토큰을 받는다
 * - **refresh 토큰은 만들지 않는다**(null). 발급·교체·재사용 감지는 APP-887 이다. 그동안 refresh 요청은 찾을 기록이 없어
 *   `invalid_grant` 다
 * - 인가 코드는 이 생성기가 아니라 SAS 동의 처리의 기본 생성기가 만든다(5분)
 *
 * 시각은 [Clock] 으로 잰다 — `/mcp` 가 만료를 같은 시계로 본다.
 */
class AgentOAuthAccessTokenGenerator(
    private val tokenCodec: AgentTokenCodec,
    private val properties: AgentOAuthProperties,
    private val clock: Clock,
) : OAuth2TokenGenerator<OAuth2Token> {
    override fun generate(context: OAuth2TokenContext): OAuth2Token? {
        if (context.tokenType != OAuth2TokenType.ACCESS_TOKEN) return null
        val issuedAt = clock.instant()
        return OAuth2AccessToken(
            OAuth2AccessToken.TokenType.BEARER,
            tokenCodec.oauthAccessToken(),
            issuedAt,
            issuedAt.plus(properties.accessTokenTtl),
            context.authorizedScopes,
        )
    }
}
