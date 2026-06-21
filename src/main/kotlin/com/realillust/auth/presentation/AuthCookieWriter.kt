package com.realillust.auth.presentation

import com.realillust.auth.application.AuthProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class AuthCookieWriter(
    private val authProperties: AuthProperties,
) {

    fun createRefreshTokenCookie(refreshToken: String): ResponseCookie {
        return ResponseCookie.from(authProperties.refreshToken.cookie.name, refreshToken)
            .httpOnly(authProperties.refreshToken.cookie.httpOnly)
            .secure(authProperties.refreshToken.cookie.secure)
            .sameSite(authProperties.refreshToken.cookie.sameSite)
            .domain(authProperties.refreshToken.cookie.domain)
            .path(authProperties.refreshToken.cookie.path)
            .maxAge(authProperties.refreshToken.ttl)
            .build()
    }

    fun createExpiredRefreshTokenCookie(): ResponseCookie {
        return ResponseCookie.from(authProperties.refreshToken.cookie.name, "")
            .httpOnly(authProperties.refreshToken.cookie.httpOnly)
            .secure(authProperties.refreshToken.cookie.secure)
            .sameSite(authProperties.refreshToken.cookie.sameSite)
            .path(authProperties.refreshToken.cookie.path)
            .maxAge(Duration.ZERO)
            .build()
    }
}
