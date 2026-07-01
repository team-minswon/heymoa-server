package com.realillust.common.presentation.api.security.oauth2

import com.realillust.auth.application.AuthProperties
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

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        log.warn(
            "OAuth2 authentication failed. uri={}, error={}",
            request.requestURI,
            exception.message,
            exception,
        )
        cookieAuthorizationRequestRepository.removeAuthorizationRequest(request, response)
        redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
    }

    companion object {
        private val log = LoggerFactory.getLogger(OAuth2AuthenticationFailureHandler::class.java)
    }
}
