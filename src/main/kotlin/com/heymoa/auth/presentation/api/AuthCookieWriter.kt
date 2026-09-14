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

    fun createRefreshTokenCookie(refreshToken: String): ResponseCookie =
        createRefreshTokenCookie(refreshToken, authProperties.refreshToken.ttl)

    /** 갱신은 값은 그대로 두고 남은 수명만큼의 [maxAge] 로 다시 내린다 (APP-624). */
    fun createRefreshTokenCookie(refreshToken: String, maxAge: Duration): ResponseCookie = createCookie(
        cookie = authProperties.refreshToken.cookie,
        value = refreshToken,
        maxAge = maxAge,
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
