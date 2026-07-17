package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.common.presentation.api.security.AuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import java.time.Duration

class OAuth2AuthenticationSuccessHandlerTest :
    DescribeSpec({
        val authProperties = authProperties()
        val loginService = mockk<OAuth2LoginService>()
        val authorizationRequestRepository = mockk<HttpCookieOAuth2AuthorizationRequestRepository>()
        val handler = OAuth2AuthenticationSuccessHandler(
            oauth2LoginService = loginService,
            authCookieWriter = AuthCookieWriter(authProperties),
            authProperties = authProperties,
            cookieOAuth2AuthorizationRequestRepository = authorizationRequestRepository,
            failureRedirectHandler = OAuth2FailureRedirectHandler(authProperties),
        )

        describe("OAuth2 인증 성공 처리") {
            it("기존 사용자는 인증 쿠키를 발급하고 returnTo로 복귀시킨다") {
                val request = request()
                val response = MockHttpServletResponse()
                every { authorizationRequestRepository.loadReturnTo(request) } returns "/workspaces"
                every { loginService(any()) } returns OAuth2LoginResult.Authenticated(
                    accessToken = "access-token",
                    refreshToken = "refresh-token",
                    returnTo = "/workspaces",
                )

                handler.onAuthenticationSuccess(request, response, authentication())

                response.getHeaders(HttpHeaders.SET_COOKIE) shouldHaveSize 2
                response.getHeaders(HttpHeaders.SET_COOKIE)[0] shouldContain "access_token=access-token"
                response.getHeaders(HttpHeaders.SET_COOKIE)[1] shouldContain "refresh_token=refresh-token"
                response.redirectedUrl shouldContain "/auth/callback"
                response.redirectedUrl shouldContain "returnTo="
            }

            it("신규 사용자는 가입 티켓 쿠키만 발급하고 가입 확인 화면으로 보낸다") {
                val request = request()
                val response = MockHttpServletResponse()
                every { authorizationRequestRepository.loadReturnTo(request) } returns "/"
                every { loginService(any()) } returns OAuth2LoginResult.SignupRequired("raw-signup-ticket")

                handler.onAuthenticationSuccess(request, response, authentication())

                response.getHeaders(HttpHeaders.SET_COOKIE) shouldHaveSize 1
                response.getHeader(HttpHeaders.SET_COOKIE) shouldContain "signup_ticket=raw-signup-ticket"
                response.getHeader(HttpHeaders.SET_COOKIE) shouldContain "Path=/v1/auth/signup"
                response.getHeader(HttpHeaders.SET_COOKIE) shouldContain "HttpOnly"
                response.redirectedUrl shouldBe "http://localhost:3000/signup/confirm"
                response.redirectedUrl shouldNotContain "raw-signup-ticket"
            }
        }
    }) {
    companion object {
        private fun request() = MockHttpServletRequest().apply {
            remoteAddr = "127.0.0.1"
            addHeader(HttpHeaders.USER_AGENT, "test-agent")
        }

        private fun authentication(): OAuth2AuthenticationToken {
            val principal = DefaultOAuth2User(
                emptyList(),
                mapOf(
                    "sub" to "google-sub",
                    "email" to "user@example.com",
                    "email_verified" to true,
                    "name" to "사용자",
                    "picture" to "https://example.com/profile.png",
                ),
                "sub",
            )
            return OAuth2AuthenticationToken(principal, emptyList(), "google")
        }

        private fun authProperties(): AuthProperties {
            val accessCookie = AuthProperties.CookieProperties("access_token", "/", null, "Lax", false, true)
            val refreshCookie = AuthProperties.CookieProperties("refresh_token", "/", null, "Lax", false, true)
            val signupCookie = AuthProperties.CookieProperties(
                "signup_ticket",
                "/v1/auth/signup",
                null,
                "Lax",
                false,
                true,
            )
            return AuthProperties(
                accessToken = AuthProperties.AccessTokenProperties("secret", Duration.ofMinutes(30), accessCookie),
                refreshToken = AuthProperties.RefreshTokenProperties(Duration.ofDays(30), "secret", refreshCookie),
                signupTicket = AuthProperties.SignupTicketProperties(Duration.ofMinutes(10), "secret", signupCookie),
                google = AuthProperties.GoogleProperties(
                    successRedirectUri = "http://localhost:3000",
                    failureRedirectUri = "http://localhost:3000/oauth2/failure",
                ),
                cors = AuthProperties.CorsProperties(
                    listOf("http://localhost:3000"),
                    listOf("GET", "POST"),
                    listOf("*"),
                    true,
                ),
            )
        }
    }
}
