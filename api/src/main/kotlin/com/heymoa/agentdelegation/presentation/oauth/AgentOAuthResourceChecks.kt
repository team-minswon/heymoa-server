package com.heymoa.agentdelegation.presentation.oauth

import org.slf4j.LoggerFactory
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationContext
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken
import org.springframework.security.web.authentication.AuthenticationConverter
import java.util.function.Consumer

/** SAS 는 `resource`(RFC 8707) 파라미터를 보지 않아 여기서 봅니다. 스프링 빈이 아닙니다. */
class AgentOAuthResourceChecks(private val resource: String) {
    private val log = LoggerFactory.getLogger(javaClass)

    val authorizationRequest = Consumer<OAuth2AuthorizationCodeRequestAuthenticationContext> { context ->
        val request = context.getAuthentication<OAuth2AuthorizationCodeRequestAuthenticationToken>()
        if (AgentOAuthClientRules.isAcceptableResource(values(request.additionalParameters[RESOURCE]), resource)) {
            return@Consumer
        }
        log.info("외부 에이전트 OAuth 인가 요청 거절: clientId={}, reason=invalid_target", request.clientId)
        val result = OAuth2AuthorizationCodeRequestAuthenticationToken(
            request.authorizationUri,
            request.clientId,
            request.principal as Authentication,
            request.redirectUri ?: context.registeredClient.redirectUris.first(),
            request.state,
            request.scopes,
            request.additionalParameters,
        )
        throw OAuth2AuthorizationCodeRequestAuthenticationException(INVALID_TARGET, result)
    }

    fun tokenRequest(delegate: AuthenticationConverter) = AuthenticationConverter { request ->
        delegate.convert(request)?.also {
            val values = request.getParameterValues(RESOURCE)?.toList().orEmpty()
            if (!AgentOAuthClientRules.isAcceptableResource(values, resource)) {
                throw OAuth2AuthenticationException(INVALID_TARGET)
            }
        }
    }

    /** SAS 는 한 번 온 파라미터를 문자열로, 여러 번 온 것을 배열로 담습니다. */
    private fun values(value: Any?): List<String> = when (value) {
        null -> emptyList()
        is Array<*> -> value.map { it.toString() }
        else -> listOf(value.toString())
    }

    private companion object {
        const val RESOURCE = "resource"
        val INVALID_TARGET = OAuth2Error(
            "invalid_target",
            "OAuth 2.0 Parameter: resource",
            "https://datatracker.ietf.org/doc/html/rfc8707#section-2",
        )
    }
}
