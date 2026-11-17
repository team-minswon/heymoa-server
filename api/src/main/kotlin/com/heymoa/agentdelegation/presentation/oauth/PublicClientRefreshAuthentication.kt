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

/** SAS 공개 클라이언트 인증은 `code_verifier` 가 있는 코드 교환만 받아, `client_id` 만 실은 refresh 요청이 401 로 끝납니다. 스프링 빈이 아닙니다. */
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

/** SAS 가 코드 교환에서 만드는 `none` 토큰은 받지 않습니다. 먼저 인증하면 PKCE 검증이 빠집니다. */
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
