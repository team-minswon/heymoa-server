package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.common.presentation.api.security.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

@Component
class OAuth2AuthenticationSuccessHandler(
    private val oauth2LoginService: OAuth2LoginService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
    private val cookieOAuth2AuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
) : SimpleUrlAuthenticationSuccessHandler() {
    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oauth2Authentication = authentication as OAuth2AuthenticationToken
        val oauth2User = oauth2Authentication.principal
        val provider = AccountProvider.valueOf(oauth2Authentication.authorizedClientRegistrationId.uppercase())

        val ipAddress = getClientIp(request)
        val userAgent = request.getHeader(HttpHeaders.USER_AGENT)

        val command = OAuth2LoginCommand(
            provider = provider,
            providerAccountId = oauth2User.attributes["sub"] as String,
            email = oauth2User.attributes["email"] as String?
                ?: throw IllegalArgumentException("인증에 필요한 이메일이 없습니다."),
            name = oauth2User.attributes["name"] as String? ?: "Anonymous User",
            image = oauth2User.attributes["picture"] as String?,
            ipAddress = ipAddress,
            userAgent = userAgent,
        )
        val result = oauth2LoginService(command)

        val returnTo = cookieOAuth2AuthorizationRequestRepository.loadReturnTo(request)
        val redirectUri = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path("/auth/callback")
            .queryParam("returnTo", returnTo)
            .build()
            .toUriString()

        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(accessToken = result.accessToken).toString(),
        )
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(refreshToken = result.refreshToken).toString(),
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
