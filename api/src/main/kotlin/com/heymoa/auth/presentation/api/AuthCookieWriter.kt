package com.heymoa.auth.presentation.api

import com.heymoa.shared.infra.AuthProperties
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

    /**
     * 재로그인 증명(PRO-69, APP-1378). 접근 토큰 쿠키와 같은 속성(HttpOnly·Secure·SameSite·도메인)이라 화면 스크립트가 읽지
     * 못하고, 삭제 요청에 브라우저가 실어 보낸다.
     */
    fun createReauthProofCookie(proof: String): ResponseCookie = createCookie(
        cookie = authProperties.accessToken.cookie.copy(name = REAUTH_PROOF_COOKIE),
        value = proof,
        maxAge = authProperties.reauth.proofTtl,
    )

    fun createExpiredReauthProofCookie(): ResponseCookie = createCookie(
        cookie = authProperties.accessToken.cookie.copy(name = REAUTH_PROOF_COOKIE),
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

    companion object {
        const val REAUTH_PROOF_COOKIE = "reauth_proof"
    }
}
