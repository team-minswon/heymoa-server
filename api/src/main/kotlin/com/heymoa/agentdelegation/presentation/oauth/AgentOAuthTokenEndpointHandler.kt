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
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AccessTokenResponseAuthenticationSuccessHandler
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2ErrorAuthenticationFailureHandler
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.security.web.authentication.AuthenticationSuccessHandler

/**
 * 토큰 엔드포인트의 응답은 SAS 기본 그대로 쓰고, 그 앞에서 로그만 남긴다(APP-886). 토큰·코드 값은 남기지 않는다.
 *
 * - 발급은 INFO(`clientId`, `authorizationId`) — 어느 인가 기록(곧 어느 위임)에 토큰이 나갔는지 잇는다
 * - 인가 코드 재사용은 WARN — 새어 나간 코드를 누가 쓴 것일 수 있다. SAS 는 그 코드로 받은 토큰을 이미 무효로 했다
 *
 * **스프링 빈이 아니다.** [AgentOAuthSecurityConfig] 가 만든다.
 */
class AgentOAuthTokenEndpointHandler(private val authorizationService: OAuth2AuthorizationService) :
    AuthenticationSuccessHandler,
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
        if (error == OAuth2ErrorCodes.INVALID_GRANT) {
            reusedCodeAuthorizationId(request)?.let {
                log.warn("외부 에이전트 OAuth 인가 코드 재사용 거절: authorizationId={}", it)
            }
        }
        failure.onAuthenticationFailure(request, response, exception)
    }

    /** 이미 쓰인(무효 표시된) 코드로 온 교환이면 그 인가 기록 id. */
    private fun reusedCodeAuthorizationId(request: HttpServletRequest): String? {
        if (request.getParameter(OAuth2ParameterNames.GRANT_TYPE) != AuthorizationGrantType.AUTHORIZATION_CODE.value) {
            return null
        }
        val code = request.getParameter(OAuth2ParameterNames.CODE) ?: return null
        val authorization = authorizationService.findByToken(code, CODE) ?: return null
        val used = authorization.getToken(OAuth2AuthorizationCode::class.java)?.isInvalidated == true
        return authorization.id.takeIf { used }
    }

    private companion object {
        val CODE = OAuth2TokenType(OAuth2ParameterNames.CODE)
    }
}
