package com.realillust.support.fixture

import com.realillust.auth.application.AuthProperties
import java.time.Duration

fun testAuthProperties(
    accessTokenCookie: AuthProperties.CookieProperties = testCookieProperties("access_token"),
    refreshTokenCookie: AuthProperties.CookieProperties = testCookieProperties("refresh_token"),
    accessTokenSecret: String = "test-access-token-secret-12345678901234567890",
    refreshTokenHashSecret: String = "test-refresh-token-secret-12345678901234567890",
): AuthProperties = AuthProperties(
    accessToken = AuthProperties.AccessTokenProperties(
        secret = accessTokenSecret,
        ttl = Duration.ofMinutes(30),
        cookie = accessTokenCookie,
    ),
    refreshToken = AuthProperties.RefreshTokenProperties(
        ttl = Duration.ofDays(30),
        hashSecret = refreshTokenHashSecret,
        cookie = refreshTokenCookie,
    ),
    google = AuthProperties.GoogleProperties(
        successRedirectUri = "http://localhost:3000",
        failureRedirectUri = "http://localhost:3000/oauth2/failure",
    ),
    cors = AuthProperties.CorsProperties(
        allowedOrigins = listOf("http://localhost:3000"),
        allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"),
        allowedHeaders = listOf("*"),
        allowCredentials = true,
        pathPattern = "/**",
    ),
)

fun testCookieProperties(
    name: String,
    path: String = "/",
    domain: String? = null,
    sameSite: String = "Lax",
    secure: Boolean = true,
    httpOnly: Boolean = true,
): AuthProperties.CookieProperties = AuthProperties.CookieProperties(
    name = name,
    path = path,
    domain = domain,
    sameSite = sameSite,
    secure = secure,
    httpOnly = httpOnly,
)
