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
     * [rotationGrace]는 회전 직후 직전 토큰을 계속 받아 주는 창입니다. 동시에 들어온 재발급
     * 요청이 하나만 이기는 것은 정상이고, 진 쪽을 침해로 보면 로그인이 풀립니다 (APP-347).
     */
    data class RefreshTokenProperties(
        val ttl: Duration,
        val rotationGrace: Duration,
        /**
         * 유예 밖에서도 직전 토큰으로 새 쌍을 내주는 창입니다 (APP-599). 회전 응답이 브라우저에
         * 닿지 못한 세션이 access token 만료 뒤 돌아오는 시간을 덮어야 합니다.
         */
        val healWindow: Duration,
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
