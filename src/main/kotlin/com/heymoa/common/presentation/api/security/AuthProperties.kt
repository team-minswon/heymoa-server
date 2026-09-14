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

    /** [ttl]은 로그인부터가 아니라 마지막 갱신부터입니다. */
    data class RefreshTokenProperties(val ttl: Duration, val hashSecret: String, val cookie: CookieProperties)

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
