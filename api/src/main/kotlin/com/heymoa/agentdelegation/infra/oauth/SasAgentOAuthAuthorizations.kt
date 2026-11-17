package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.ActiveOAuthAccessToken
import com.heymoa.agentdelegation.application.AgentOAuthAuthorizations
import com.heymoa.agentdelegation.application.PendingAgentOAuthConsent
import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationProvider
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationToken
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import org.springframework.web.util.UriUtils
import java.net.URI
import java.time.Instant

/**
 * 인가 서버 문맥을 직접 세웁니다. SAS 동의 처리는 [AuthorizationServerContextHolder] 값을 쓰는데 그 값은 인가 서버 체인의
 * 필터만 채웁니다. 동의 API 는 쿠키 체인에 있어 비워 두면 토큰 문맥 빌더가 null 을 거부합니다.
 */
@Component
class SasAgentOAuthAuthorizations(
    private val authorizationService: OAuth2AuthorizationService,
    private val registeredClientRepository: RegisteredClientRepository,
    consentService: OAuth2AuthorizationConsentService,
    private val settings: AuthorizationServerSettings,
    private val endpoints: AgentOAuthEndpoints,
) : AgentOAuthAuthorizations {
    private val consentProvider =
        OAuth2AuthorizationConsentAuthenticationProvider(
            registeredClientRepository,
            authorizationService,
            consentService,
        )

    override fun findPendingConsent(state: String, userId: String): PendingAgentOAuthConsent? {
        val authorization = authorizationService.findByToken(state, STATE) ?: return null
        if (authorization.principalName != userId) return null
        val request = authorization.getAttribute<OAuth2AuthorizationRequest>(AUTHORIZATION_REQUEST) ?: return null
        val client = registeredClientRepository.findById(authorization.registeredClientId) ?: return null
        val redirectUri = request.redirectUri ?: client.redirectUris.first()
        return PendingAgentOAuthConsent(
            state = state,
            authorizationId = authorization.id,
            registeredClientId = client.id,
            clientId = client.clientId,
            clientName = client.clientName,
            redirectHost = requireNotNull(URI(redirectUri).host),
            scopes = request.scopes,
        )
    }

    override fun approve(consent: PendingAgentOAuthConsent, userId: String, scopes: Set<String>): String {
        val result = authenticate(consent, userId, scopes)
        val code = requireNotNull(result.authorizationCode) { "SAS 동의 처리가 인가 코드 없이 끝났다" }
        return redirect(requireNotNull(result.redirectUri), result.state) {
            queryParam(OAuth2ParameterNames.CODE, code.tokenValue)
        }
    }

    override fun deny(consent: PendingAgentOAuthConsent, userId: String): String {
        try {
            authenticate(consent, userId, emptySet())
        } catch (e: OAuth2AuthorizationCodeRequestAuthenticationException) {
            val request = e.authorizationCodeRequestAuthentication
            if (e.error.errorCode == OAuth2ErrorCodes.ACCESS_DENIED && request?.redirectUri != null) {
                return redirect(request.redirectUri!!, request.state) {
                    queryParam(OAuth2ParameterNames.ERROR, OAuth2ErrorCodes.ACCESS_DENIED)
                }
            }
            throw e
        }
        error("SAS 동의 처리가 scope 없는 동의를 거절하지 않았다")
    }

    override fun findActiveAccessToken(accessToken: String, now: Instant): ActiveOAuthAccessToken? {
        val authorization = authorizationService.findByToken(accessToken, OAuth2TokenType.ACCESS_TOKEN) ?: return null
        val token = authorization.accessToken ?: return null
        val expiresAt = token.token.expiresAt ?: return null
        if (token.isInvalidated || !now.isBefore(expiresAt)) return null
        return ActiveOAuthAccessToken(authorization.id, token.token.scopes)
    }

    private fun authenticate(
        consent: PendingAgentOAuthConsent,
        userId: String,
        scopes: Set<String>,
    ): OAuth2AuthorizationCodeRequestAuthenticationToken {
        val principal = UsernamePasswordAuthenticationToken.authenticated(userId, null, emptyList())
        val token = OAuth2AuthorizationConsentAuthenticationToken(
            endpoints.issuer + settings.authorizationEndpoint,
            consent.clientId,
            principal,
            consent.state,
            scopes,
            null,
        )
        AuthorizationServerContextHolder.setContext(serverContext())
        try {
            return consentProvider.authenticate(token) as OAuth2AuthorizationCodeRequestAuthenticationToken
        } catch (e: OAuth2AuthorizationCodeRequestAuthenticationException) {
            if (e.error.errorCode ==
                OAuth2ErrorCodes.INVALID_REQUEST
            ) {
                throw AgentOAuthRequestNotFoundException(cause = e)
            }
            throw e
        } finally {
            AuthorizationServerContextHolder.resetContext()
        }
    }

    private fun serverContext() = object : AuthorizationServerContext {
        override fun getIssuer(): String = endpoints.issuer

        override fun getAuthorizationServerSettings(): AuthorizationServerSettings = settings
    }

    private fun redirect(redirectUri: String, state: String?, params: UriComponentsBuilder.() -> Unit): String {
        val builder = UriComponentsBuilder.fromUriString(redirectUri).apply(params)
        if (!state.isNullOrBlank()) {
            builder.queryParam(OAuth2ParameterNames.STATE, UriUtils.encode(state, Charsets.UTF_8))
        }
        return builder.build(true).toUriString()
    }

    private companion object {
        val STATE = OAuth2TokenType(OAuth2ParameterNames.STATE)
        val AUTHORIZATION_REQUEST: String = OAuth2AuthorizationRequest::class.java.name
    }
}
