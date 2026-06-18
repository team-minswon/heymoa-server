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
        return ResponseCookie.from(authProperties.refreshToken.cookieName, refreshToken)
            .httpOnly(true)
            .secure(authProperties.refreshToken.secure)
            .sameSite(authProperties.refreshToken.sameSite)
            .path(authProperties.refreshToken.cookiePath)
            .maxAge(authProperties.refreshToken.ttl)
            .build()
    }

    fun createExpiredRefreshTokenCookie(): ResponseCookie {
        return ResponseCookie.from(authProperties.refreshToken.cookieName, "")
            .httpOnly(true)
            .secure(authProperties.refreshToken.secure)
            .sameSite(authProperties.refreshToken.sameSite)
            .path(authProperties.refreshToken.cookiePath)
            .maxAge(Duration.ZERO)
            .build()
    }
}
