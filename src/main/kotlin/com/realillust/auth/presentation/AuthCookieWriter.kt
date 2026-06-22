package com.realillust.auth.presentation

import com.realillust.auth.application.AuthProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class AuthCookieWriter(
    private val authProperties: AuthProperties,
) {

    fun createAccessTokenCookie(accessToken: String): ResponseCookie {
        return createCookie(
            cookie = authProperties.accessToken.cookie,
            value = accessToken,
            maxAge = authProperties.accessToken.ttl,
        )
    }

    fun createRefreshTokenCookie(refreshToken: String): ResponseCookie {
        return createCookie(
            cookie = authProperties.refreshToken.cookie,
            value = refreshToken,
            maxAge = authProperties.refreshToken.ttl,
        )
    }

    fun createExpiredAccessTokenCookie(): ResponseCookie {
        return createCookie(
            cookie = authProperties.accessToken.cookie,
            value = "",
            maxAge = Duration.ZERO,
        )
    }

    fun createExpiredRefreshTokenCookie(): ResponseCookie {
        return createCookie(
            cookie = authProperties.refreshToken.cookie,
            value = "",
            maxAge = Duration.ZERO,
        )
    }

    private fun createCookie(
        cookie: AuthProperties.CookieProperties,
        value: String,
        maxAge: Duration,
    ): ResponseCookie {
        return ResponseCookie.from(cookie.name, value)
            .httpOnly(cookie.httpOnly)
            .secure(cookie.secure)
            .sameSite(cookie.sameSite)
            .domain(cookie.domain)
            .path(cookie.path)
            .maxAge(maxAge)
            .build()
    }
}
