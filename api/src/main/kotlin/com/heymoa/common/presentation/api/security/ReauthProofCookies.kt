package com.heymoa.common.presentation.api.security

import com.heymoa.shared.infra.AuthProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 재로그인 증명 쿠키(PRO-69, APP-1378). 접근 토큰 쿠키와 같은 속성(HttpOnly·Secure·SameSite·도메인)이라 화면 스크립트가 읽지
 * 못하고 삭제 요청에 브라우저가 실어 보낸다. 재로그인 콜백이 내리고, 탈퇴·워크스페이스 삭제가 성공하면 지운다.
 */
@Component
class ReauthProofCookies(private val authProperties: AuthProperties) {
    fun issue(proof: String): ResponseCookie = cookie(proof, authProperties.reauth.proofTtl)

    fun expire(): ResponseCookie = cookie("", Duration.ZERO)

    private fun cookie(value: String, maxAge: Duration): ResponseCookie {
        val base = authProperties.accessToken.cookie
        return ResponseCookie.from(NAME, value)
            .httpOnly(base.httpOnly)
            .secure(base.secure)
            .sameSite(base.sameSite)
            .domain(base.domain)
            .path(base.path)
            .maxAge(maxAge)
            .build()
    }

    companion object {
        const val NAME = "reauth_proof"
    }
}
