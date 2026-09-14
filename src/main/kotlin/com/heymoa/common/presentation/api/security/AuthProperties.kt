package com.heymoa.common.presentation.api.security

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "auth")
data class AuthProperties(
    val accessToken: AccessTokenProperties,
    val refreshToken: RefreshTokenProperties,
    val google: GoogleProperties,
    val cors: CorsProperties,
) {
    data class AccessTokenProperties(val secret: String, val ttl: Duration, val cookie: CookieProperties)

    /**
     * [ttl]은 마지막 갱신부터의 수명(슬라이딩), [absoluteTtl]은 로그인부터의 상한입니다. 토큰 값이
     * 로그인부터 로그아웃까지 같으므로(APP-624) 상한이 없으면 한 번 새어 나간 값이 영원히 삽니다.
     */
    data class RefreshTokenProperties(
        val ttl: Duration,
        val absoluteTtl: Duration,
        val hashSecret: String,
        val cookie: CookieProperties,
    )

    data class CookieProperties(
        val name: String,
        val path: String,
        val domain: String?,
        val sameSite: String,
        val secure: Boolean,
        val httpOnly: Boolean,
    )

    data class GoogleProperties(val successRedirectUri: String, val failureRedirectUri: String)

    data class CorsProperties(
        val allowedOrigins: List<String>,
        val allowedMethods: List<String>,
        val allowedHeaders: List<String>,
        val allowCredentials: Boolean,
    )
}
