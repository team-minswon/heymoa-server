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
        log.warn(
            "OAuth2 인증 실패: uri={}, exception={}",
            request.requestURI,
            exception.javaClass.simpleName,
            exception,
        )

        cookieAuthorizationRequestRepository.removeAuthorizationRequest(request, response)
        redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
    }
}
