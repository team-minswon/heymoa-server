package com.heymoa.common.presentation.api.security.oauth2

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.stereotype.Component

@Component
class OAuth2AuthenticationFailureHandler(
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val failureRedirectHandler: OAuth2FailureRedirectHandler,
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
        failureRedirectHandler.redirect(request, response)
    }
}
