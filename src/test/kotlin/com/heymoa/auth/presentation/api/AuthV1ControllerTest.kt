package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.RefreshTokensResult
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie

class AuthV1ControllerTest :
    DescribeSpec({
        val refreshTokensService = mockk<RefreshTokensService>()
        val logoutService = mockk<LogoutService>()
        val authCookieWriter = mockk<AuthCookieWriter>()
        val controller = AuthV1Controller(refreshTokensService, logoutService, authCookieWriter)

        describe("토큰 재발급") {
            it("토큰은 쿠키로만 전달하고 본문에는 성공 메시지만 반환한다") {
                val request = mockk<HttpServletRequest>()
                val response = mockk<HttpServletResponse>(relaxed = true)
                val accessCookie = ResponseCookie.from("access_token", "next-access").build()
                val refreshCookie = ResponseCookie.from("refresh_token", "next-refresh").build()
                every { request.getHeader("X-Forwarded-For") } returns null
                every { request.remoteAddr } returns "127.0.0.1"
                every { refreshTokensService(any()) } returns RefreshTokensResult("next-access", "next-refresh")
                every { authCookieWriter.createAccessTokenCookie("next-access") } returns accessCookie
                every { authCookieWriter.createRefreshTokenCookie("next-refresh") } returns refreshCookie

                val result = controller.refreshTokens(request, response, "test-agent", "old-refresh")

                result.statusCode.value() shouldBe 200
                result.body?.data?.message shouldBe "토큰이 갱신되었습니다."
                result.body?.data.toString().contains("next-access") shouldBe false
                result.body?.data.toString().contains("next-refresh") shouldBe false
                verify { response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString()) }
                verify { response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString()) }
            }
        }

        describe("로그아웃") {
            it("성공 메시지 응답을 반환하고 인증 쿠키를 만료한다") {
                val response = mockk<HttpServletResponse>(relaxed = true)
                val accessCookie = ResponseCookie.from("access_token", "").maxAge(0).build()
                val refreshCookie = ResponseCookie.from("refresh_token", "").maxAge(0).build()
                every { logoutService(any()) } returns Unit
                every { authCookieWriter.createExpiredAccessTokenCookie() } returns accessCookie
                every { authCookieWriter.createExpiredRefreshTokenCookie() } returns refreshCookie

                val result = controller.logout("refresh-token", response)

                result.statusCode.value() shouldBe 200
                result.body?.data?.message shouldBe "성공적으로 로그아웃했습니다."
                verify { response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString()) }
                verify { response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString()) }
            }
        }
    })
