package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "auth")
data class AuthProperties(
    val accessToken: AccessTokenProperties,
    val refreshToken: RefreshTokenProperties,
    val google: GoogleProperties,
    val cors: CorsProperties,
    val reauth: ReauthProperties = ReauthProperties(),
) {
    /**
     * 되돌릴 수 없는 삭제의 재로그인 증명(PRO-69, APP-1378). [proofTtl] 은 증명이 사는 시간, [maxAuthAge] 는 ID 토큰 `auth_time`
     * 이 지금으로부터 이만큼 안이어야 하는 한도, [requireAuthTime] 은 `auth_time` 이 없을 때 거절할지다(Google 콘솔에서 켜야 실린다).
     */
    data class ReauthProperties(
        val proofTtl: Duration = Duration.ofMinutes(5),
        val maxAuthAge: Duration = Duration.ofMinutes(10),
        val requireAuthTime: Boolean = false,
    )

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
