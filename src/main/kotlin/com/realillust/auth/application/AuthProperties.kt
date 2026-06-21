package com.realillust.auth.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "auth")
data class AuthProperties(
    val accessToken: AccessTokenProperties,
    val refreshToken: RefreshTokenProperties,
    val google: GoogleProperties,
    val cors: CorsProperties,
) {
    data class AccessTokenProperties(
        val secret: String,
        val ttl: Duration,
    )

    data class RefreshTokenProperties(
        val ttl: Duration,
        val cookieName: String,
        val cookiePath: String,
        val cookieDomain: String?,
        val sameSite: String,
        val secure: Boolean,
        val hashSecret: String,
    )

    data class GoogleProperties(
        val successRedirectUri: String,
        val failureRedirectUri: String,
    )

    data class CorsProperties(
        val allowedOrigins: List<String>,
        val allowedMethods: List<String>,
        val allowedHeaders: List<String>,
        val allowCredentials: Boolean,
        val pathPattern: String,
    )
}
