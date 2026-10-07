package com.heymoa.agentdelegation.presentation.oauth

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.AuthenticationProvider
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.web.authentication.AuthenticationConverter

/**
 * 공개 클라이언트(`token_endpoint_auth_method=none`)의 갱신 요청을 읽는다(APP-887).
 *
 * SAS 의 공개 클라이언트 인증은 `code_verifier` 가 있는 코드 교환만 받아, Claude Code·Codex 처럼 `client_id` 만 실어
 * 오는 `grant_type=refresh_token` 요청은 클라이언트 인증에서 401 로 끝난다. 비밀·`Authorization` 헤더 없이 `client_id`
 * 하나만 온 갱신 요청을 [PublicClientRefreshAuthenticationProvider] 가 판정할 토큰으로 바꾼다.
 *
 * **스프링 빈이 아니다.** [AgentOAuthSecurityConfig] 가 토큰 엔드포인트 클라이언트 인증에 끼운다.
 */
class PublicClientRefreshAuthenticationConverter : AuthenticationConverter {
    override fun convert(request: HttpServletRequest): Authentication? {
        if (request.getParameter(OAuth2ParameterNames.GRANT_TYPE) !=
            AuthorizationGrantType.REFRESH_TOKEN.value
        ) {
            return null
        }
        if (request.getParameter(OAuth2ParameterNames.CLIENT_SECRET) != null) return null
        if (request.getHeader(HttpHeaders.AUTHORIZATION) != null) return null
        val clientIds = request.getParameterValues(OAuth2ParameterNames.CLIENT_ID) ?: return null
        val clientId = clientIds.singleOrNull()?.takeIf { it.isNotBlank() }
            ?: throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_REQUEST)
        return OAuth2ClientAuthenticationToken(
            clientId,
            ClientAuthenticationMethod.NONE,
            null,
            mapOf(OAuth2ParameterNames.GRANT_TYPE to AuthorizationGrantType.REFRESH_TOKEN.value),
        )
    }
}

/**
 * [PublicClientRefreshAuthenticationConverter] 가 만든 토큰만 인증한다 — `none` 으로 등록된 클라이언트일 때만이다.
 *
 * - 기밀 클라이언트(`client_secret_basic`·`client_secret_post`)의 `client_id` 만으로는 인증하지 않는다. 사칭이다
 * - 등록되지 않은 `client_id` 는 `invalid_client` 다
 * - **SAS 가 코드 교환에서 만드는 `none` 토큰은 받지 않는다.** 그 토큰은 SAS 의 공개 클라이언트 인증이 PKCE
 *   (`code_verifier`)를 검증해야 한다. 여기서 먼저 인증해 버리면 PKCE 가 빠진다 — 그래서 갱신 요청 표지(`grant_type`)와
 *   `code_verifier` 없음을 함께 본다
 */
class PublicClientRefreshAuthenticationProvider(private val clients: RegisteredClientRepository) :
    AuthenticationProvider {
    override fun authenticate(authentication: Authentication): Authentication? {
        val token = authentication as OAuth2ClientAuthenticationToken
        val parameters = token.additionalParameters
        val isRefreshRequest = token.clientAuthenticationMethod == ClientAuthenticationMethod.NONE &&
            token.credentials == null &&
            parameters[OAuth2ParameterNames.GRANT_TYPE] == AuthorizationGrantType.REFRESH_TOKEN.value &&
            PkceParameterNames.CODE_VERIFIER !in parameters
        if (!isRefreshRequest) return null
        val client = clients.findByClientId(token.principal as String)
        if (client == null || ClientAuthenticationMethod.NONE !in client.clientAuthenticationMethods) {
            throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT)
        }
        return OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null)
    }

    override fun supports(authentication: Class<*>): Boolean =
        OAuth2ClientAuthenticationToken::class.java.isAssignableFrom(authentication)
}
