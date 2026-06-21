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
        return refreshTokenCookieBuilder(refreshToken)
            .httpOnly(true)
            .secure(authProperties.refreshToken.secure)
            .sameSite(authProperties.refreshToken.sameSite)
            .path(authProperties.refreshToken.cookiePath)
            .maxAge(authProperties.refreshToken.ttl)
            .build()
    }

    fun createExpiredRefreshTokenCookie(): ResponseCookie {
        return refreshTokenCookieBuilder("")
            .httpOnly(true)
            .secure(authProperties.refreshToken.secure)
            .sameSite(authProperties.refreshToken.sameSite)
            .path(authProperties.refreshToken.cookiePath)
            .maxAge(Duration.ZERO)
            .build()
    }

    private fun refreshTokenCookieBuilder(value: String): ResponseCookie.ResponseCookieBuilder {
        val builder = ResponseCookie.from(authProperties.refreshToken.cookieName, value)
        val domain = authProperties.refreshToken.cookieDomain?.takeIf {
            it.isNotBlank() && !it.equals("localhost", ignoreCase = true)
        }

        return if (domain == null) builder else builder.domain(domain)
    }
}
