package com.heymoa.agentdelegation.presentation.oauth

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.server.ServletServerHttpResponse
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.web.util.UriComponentsBuilder
import org.springframework.web.util.UriUtils

/**
 * 인가 요청 오류 응답. SAS 기본 처리와 같되, **돌아갈 주소를 믿을 수 없을 때 `sendError(400)` 대신 본문을 직접 쓴다.**
 *
 * `sendError` 는 `/error` 로 다시 디스패치되는데, 그 디스패치에서는 쿠키 인증 필터가 돌지 않아(`OncePerRequestFilter` 가
 * 오류 디스패치를 건너뛴다) 쿠키 체인이 「로그인 안 됨」 401 로 덮는다. 에이전트는 400 OAuth 오류를 받아야 한다.
 *
 * 돌아갈 주소가 확인된 오류(PKCE 없음 등)는 SAS 처럼 그 주소로 `error`·`state` 를 붙여 돌려보낸다.
 */
class AgentOAuthAuthorizationErrorHandler : AuthenticationFailureHandler {
    private val errorConverter = OAuth2ErrorHttpMessageConverter()

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        val error = (exception as? OAuth2AuthenticationException)?.error
            ?: OAuth2Error(OAuth2ErrorCodes.INVALID_REQUEST)
        val authorization = (exception as? OAuth2AuthorizationCodeRequestAuthenticationException)
            ?.authorizationCodeRequestAuthentication
        val redirectUri = authorization?.redirectUri
        if (redirectUri.isNullOrBlank()) {
            response.status = HttpStatus.BAD_REQUEST.value()
            errorConverter.write(error, null, ServletServerHttpResponse(response))
            return
        }
        val target = UriComponentsBuilder.fromUriString(redirectUri)
            .queryParam("error", error.errorCode)
            .apply {
                error.description?.takeIf { it.isNotBlank() }?.let { queryParam("error_description", encode(it)) }
            }
            .apply { error.uri?.takeIf { it.isNotBlank() }?.let { queryParam("error_uri", encode(it)) } }
            .apply { authorization.state?.takeIf { it.isNotBlank() }?.let { queryParam("state", encode(it)) } }
            .build(true)
            .toUriString()
        response.sendRedirect(target)
    }

    private fun encode(value: String) = UriUtils.encode(value, Charsets.UTF_8)
}
