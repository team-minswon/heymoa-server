package com.heymoa.common.presentation.api.security

import com.heymoa.shared.infra.AuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.http.Cookie
import org.springframework.mock.web.MockHttpServletRequest

class CookieBearerTokenResolverTest :
    DescribeSpec({
        val authProperties = mockk<AuthProperties>()
        val cookieProperties = mockk<AuthProperties.CookieProperties>()
        val accessProperties = mockk<AuthProperties.AccessTokenProperties>()
        every { authProperties.accessToken } returns accessProperties
        every { accessProperties.cookie } returns cookieProperties
        every { cookieProperties.name } returns "access_token"

        val resolver = CookieBearerTokenResolver(authProperties)

        fun request(method: String, uri: String) = MockHttpServletRequest(method, uri).apply {
            setCookies(Cookie("access_token", "x.y.z"))
        }

        describe("access 쿠키가 있으면") {
            it("세션 읽기의 정확한 GET만 직접 검증하게 넘기지 않습니다") {
                resolver.resolve(request("GET", "/v1/auth/session")).shouldBeNull()
                resolver.resolve(request("POST", "/v1/auth/session")) shouldBe "x.y.z"
                resolver.resolve(request("GET", "/v1/auth/session/")) shouldBe "x.y.z"
            }
            it("연결 티켓이 붙은 소켓 핸드셰이크에서는 넘기지 않고, 티켓이 없으면 넘긴다") {
                resolver.resolve(
                    request("GET", "/ws/transcriptions").apply {
                        setParameter("ticket", "t")
                    },
                ).shouldBeNull()
                resolver.resolve(request("GET", "/ws/transcriptions")) shouldBe "x.y.z"
                resolver.resolve(request("GET", "/v1/users/me").apply { setParameter("ticket", "t") }) shouldBe "x.y.z"
            }
            it("일반 요청에서는 그 값을 bearer 토큰으로 넘긴다") {
                resolver.resolve(request("GET", "/v1/users/me")) shouldBe "x.y.z"
            }

            // 깨졌거나 만료된 access 쿠키가 있으면 resource server 필터가 컨트롤러 전에 401을 내서
            // 재발급 자체가 안 된다. 이 두 경로는 access 토큰을 쓰지 않으니 넘기지 않는다.
            it("재발급 요청에서는 넘기지 않는다") {
                resolver.resolve(request("POST", "/v1/auth/refresh")).shouldBeNull()
            }

            it("메일 수신거부 요청에서는 넘기지 않는다") {
                resolver.resolve(request("GET", "/v1/mail/unsubscribe")).shouldBeNull()
                resolver.resolve(request("POST", "/v1/mail/unsubscribe")).shouldBeNull()
            }

            it("로그아웃 요청에서는 넘기지 않는다") {
                resolver.resolve(request("POST", "/v1/auth/logout")).shouldBeNull()
            }
        }
    })
