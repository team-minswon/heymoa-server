package com.realillust.common.presentation.security

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.AuthService
import com.realillust.auth.presentation.AuthCookieWriter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component

@Component
class OAuth2AuthenticationSuccessHandler(
    private val authService: AuthService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
) : SimpleUrlAuthenticationSuccessHandler() {

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oauth2User = authentication.principal as OAuth2User
        val userAgent = request.getHeader(HttpHeaders.USER_AGENT)
        val ipAddress = getClientIp(request)

        val result = authService.handleOAuth2Login(oauth2User, ipAddress, userAgent)
        val cookie = authCookieWriter.createRefreshTokenCookie(result.refreshToken)
        
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
        redirectStrategy.sendRedirect(request, response, authProperties.google.successRedirectUri)
    }

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
