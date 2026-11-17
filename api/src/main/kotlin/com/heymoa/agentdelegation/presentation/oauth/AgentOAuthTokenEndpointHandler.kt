package com.heymoa.agentdelegation.presentation.oauth

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.Authentication
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AccessTokenResponseAuthenticationSuccessHandler
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2ErrorAuthenticationFailureHandler
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.security.web.authentication.AuthenticationSuccessHandler

class AgentOAuthTokenEndpointHandler(
    private val authorizationService: OAuth2AuthorizationService,
    private val registeredClients: RegisteredClientRepository,
) : AuthenticationSuccessHandler,
    AuthenticationFailureHandler {
    private val log = LoggerFactory.getLogger(javaClass)
    private val success = OAuth2AccessTokenResponseAuthenticationSuccessHandler()
    private val failure = OAuth2ErrorAuthenticationFailureHandler()

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val issued = authentication as OAuth2AccessTokenAuthenticationToken
        val authorization = authorizationService.findByToken(
            issued.accessToken.tokenValue,
            OAuth2TokenType.ACCESS_TOKEN,
        )
        log.info(
            "외부 에이전트 OAuth 토큰 발급 완료: clientId={}, authorizationId={}, grantType={}",
            issued.registeredClient.clientId,
            authorization?.id,
            request.getParameter(OAuth2ParameterNames.GRANT_TYPE),
        )
        success.onAuthenticationSuccess(request, response, authentication)
    }

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        val error = (exception as? OAuth2AuthenticationException)?.error?.errorCode
        val reusedCode = if (error == OAuth2ErrorCodes.INVALID_GRANT) reusedCodeAuthorizationId(request) else null
        if (reusedCode != null) {
            log.warn("외부 에이전트 OAuth 인가 코드 재사용 거절: authorizationId={}", reusedCode)
        } else {
            log.info(
                "외부 에이전트 OAuth 토큰 발급 거절: clientId={}, grantType={}, reason={}",
                registeredClientId(request),
                knownGrantType(request),
                error ?: exception.javaClass.simpleName,
            )
        }
        failure.onAuthenticationFailure(request, response, exception)
    }

    private fun reusedCodeAuthorizationId(request: HttpServletRequest): String? {
        if (request.getParameter(OAuth2ParameterNames.GRANT_TYPE) != AuthorizationGrantType.AUTHORIZATION_CODE.value) {
            return null
        }
        val code = request.getParameter(OAuth2ParameterNames.CODE) ?: return null
        val authorization = authorizationService.findByToken(code, CODE) ?: return null
        val used = authorization.getToken(OAuth2AuthorizationCode::class.java)?.isInvalidated == true
        return authorization.id.takeIf { used }
    }

    private fun registeredClientId(request: HttpServletRequest): String? {
        val clientId = request.getParameter(OAuth2ParameterNames.CLIENT_ID)?.takeIf { it.isNotBlank() } ?: return null
        return registeredClients.findByClientId(clientId)?.clientId
    }

    private fun knownGrantType(request: HttpServletRequest): String? {
        val grantType = request.getParameter(OAuth2ParameterNames.GRANT_TYPE) ?: return null
        return grantType.takeIf { it in KNOWN_GRANT_TYPES } ?: "other"
    }

    private companion object {
        val CODE = OAuth2TokenType(OAuth2ParameterNames.CODE)
        val KNOWN_GRANT_TYPES = setOf(
            AuthorizationGrantType.AUTHORIZATION_CODE.value,
            AuthorizationGrantType.REFRESH_TOKEN.value,
        )
    }
}
