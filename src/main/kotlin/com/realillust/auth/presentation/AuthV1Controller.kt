package com.realillust.auth.presentation

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.AuthService
import com.realillust.auth.application.dto.LogoutCommand
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.domain.exception.AuthException
import com.realillust.auth.presentation.dto.AuthTokenResponse
import com.realillust.auth.presentation.dto.toResponse
import com.realillust.common.presentation.response.AppResponse
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import java.time.Duration
import java.util.UUID

@RestController
@RequestMapping("/api/v1/auth")
class AuthV1Controller(
    private val authService: AuthService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
) {

    @GetMapping("/google/authorize")
    fun googleAuthorize(response: HttpServletResponse) {
        val state = UUID.randomUUID().toString()
        val stateCookie = ResponseCookie.from("oauth_state", state)
            .httpOnly(true)
            .secure(authProperties.refreshToken.secure)
            .sameSite(authProperties.refreshToken.sameSite)
            .path("/")
            .maxAge(Duration.ofMinutes(10))
            .build()
        response.addCookie(stateCookie)

        val authorizationUrl = UriComponentsBuilder.fromUriString(authProperties.google.authorizationUri)
            .queryParam("client_id", authProperties.google.clientId)
            .queryParam("redirect_uri", authProperties.google.redirectUri)
            .queryParam("response_type", "code")
            .queryParam("scope", authProperties.google.scopes.joinToString(" "))
            .queryParam("state", state)
            .build()
            .toUriString()

        response.sendRedirect(authorizationUrl)
    }

    @GetMapping("/google/callback")
    fun googleCallback(
        @RequestParam("code", required = false) code: String?,
        @RequestParam("state", required = false) state: String?,
        @CookieValue(name = "oauth_state", required = false) oauthStateCookie: String?,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        response: HttpServletResponse,
    ) {
        val clearStateCookie = ResponseCookie.from("oauth_state", "")
            .httpOnly(true)
            .secure(authProperties.refreshToken.secure)
            .sameSite(authProperties.refreshToken.sameSite)
            .path("/")
            .maxAge(Duration.ZERO)
            .build()
        response.addCookie(clearStateCookie)

        if (state == null || oauthStateCookie == null || state != oauthStateCookie || code == null) {
            response.sendRedirect(authProperties.google.failureRedirectUri)
            return
        }

        try {
            val result = authService.loginWithGoogleCode(code, userAgent)
            response.addCookie(authCookieWriter.createRefreshTokenCookie(result.refreshToken))
            response.sendRedirect(authProperties.google.successRedirectUri)
        } catch (e: Exception) {
            response.sendRedirect(authProperties.google.failureRedirectUri)
        }
    }

    @PostMapping("/refresh")
    fun refresh(
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        response: HttpServletResponse,
        @CookieValue(name = "\${realillust.auth.refresh-token.cookie-name}", required = false) refreshToken: String?,
    ): AppResponse<AuthTokenResponse> {
        return try {
            val result = authService.refresh(
                RefreshCommand(
                    refreshToken = refreshToken,
                    userAgent = userAgent,
                ),
            )
            response.addCookie(authCookieWriter.createRefreshTokenCookie(result.refreshToken))
            AppResponse.success(result.toResponse())
        } catch (e: AuthException) {
            response.addCookie(authCookieWriter.createExpiredRefreshTokenCookie())
            throw e
        }
    }

    @PostMapping("/logout")
    fun logout(
        @CookieValue(name = "\${realillust.auth.refresh-token.cookie-name}", required = false) refreshToken: String?,
        response: HttpServletResponse,
    ): AppResponse<Unit> {
        authService.logout(LogoutCommand(refreshToken))
        response.addCookie(authCookieWriter.createExpiredRefreshTokenCookie())
        return AppResponse.success(Unit)
    }

    private fun HttpServletResponse.addCookie(cookie: ResponseCookie) {
        addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
    }
}
