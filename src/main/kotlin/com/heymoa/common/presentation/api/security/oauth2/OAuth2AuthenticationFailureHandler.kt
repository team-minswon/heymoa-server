package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.common.presentation.api.security.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.stereotype.Component

@Component
class OAuth2AuthenticationFailureHandler(
    private val authProperties: AuthProperties,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
) : SimpleUrlAuthenticationFailureHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        // 사용자가 동의를 취소하는 것도 이 경로입니다. 예외 이름과 요청 경로면 충분합니다.
        log.warn(
            "OAuth2 인증 실패: uri={}, exception={}",
            request.requestURI,
            exception.javaClass.simpleName,
        )

        cookieAuthorizationRequestRepository.removeAuthorizationRequest(request, response)
        redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
    }
}
