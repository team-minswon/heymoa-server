package com.heymoa.auth.presentation.api

import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class AuthCookieWriter(private val authProperties: AuthProperties) {
    fun createAccessTokenCookie(accessToken: String): ResponseCookie = createCookie(
        cookie = authProperties.accessToken.cookie,
        value = accessToken,
        maxAge = authProperties.accessToken.ttl,
    )

    fun createRefreshTokenCookie(refreshToken: String): ResponseCookie = createCookie(
        cookie = authProperties.refreshToken.cookie,
        value = refreshToken,
        maxAge = authProperties.refreshToken.ttl,
    )

    fun createSignupTicketCookie(signupTicket: String): ResponseCookie = createCookie(
        cookie = authProperties.signupTicket.cookie,
        value = signupTicket,
        maxAge = authProperties.signupTicket.ttl,
    )

    fun createExpiredAccessTokenCookie(): ResponseCookie = createCookie(
        cookie = authProperties.accessToken.cookie,
        value = "",
        maxAge = Duration.ZERO,
    )

    fun createExpiredRefreshTokenCookie(): ResponseCookie = createCookie(
        cookie = authProperties.refreshToken.cookie,
        value = "",
        maxAge = Duration.ZERO,
    )

    fun createExpiredSignupTicketCookie(): ResponseCookie = createCookie(
        cookie = authProperties.signupTicket.cookie,
        value = "",
        maxAge = Duration.ZERO,
    )

    private fun createCookie(cookie: AuthProperties.CookieProperties, value: String, maxAge: Duration): ResponseCookie =
        ResponseCookie.from(cookie.name, value)
            .httpOnly(cookie.httpOnly)
            .secure(cookie.secure)
            .sameSite(cookie.sameSite)
            .domain(cookie.domain)
            .path(cookie.path)
            .maxAge(maxAge)
            .build()
}
