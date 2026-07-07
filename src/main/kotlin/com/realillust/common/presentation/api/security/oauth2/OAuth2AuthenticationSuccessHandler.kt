package com.realillust.common.presentation.api.security.oauth2

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.OAuth2LoginService
import com.realillust.auth.application.dto.OAuth2LoginCommand
import com.realillust.auth.presentation.api.AuthCookieWriter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

@Component
class OAuth2AuthenticationSuccessHandler(
    private val oauth2LoginService: OAuth2LoginService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
) : SimpleUrlAuthenticationSuccessHandler() {

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oauth2User = authentication.principal as OAuth2User
        val userAgent = request.getHeader(HttpHeaders.USER_AGENT)
        val ipAddress = getClientIp(request)

        val result = oauth2LoginService(
            OAuth2LoginCommand(
                providerAccountId = oauth2User.attributes["sub"] as String,
                email = oauth2User.attributes["email"] as String?
                    ?: throw IllegalArgumentException("인증에 필요한 이메일이 없습니다."),
                name = oauth2User.attributes["name"] as String? ?: "Google User",
                image = oauth2User.attributes["picture"] as String?,
                emailVerified = oauth2User.attributes["email_verified"] as Boolean? ?: false,
                ipAddress = ipAddress,
                userAgent = userAgent,
            ),
        )
        val returnTo = cookieAuthorizationRequestRepository.loadReturnTo(request)
        val redirectUri = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path("/auth/callback")
            .queryParam("returnTo", returnTo)
            .build()
            .toUriString()

        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
        )
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
        )
        redirectStrategy.sendRedirect(request, response, redirectUri)
    }

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
