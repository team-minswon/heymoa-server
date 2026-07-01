package com.realillust.common.presentation.security

import com.realillust.common.presentation.api.security.CookieBearerTokenResolver
import com.realillust.support.fixture.testAuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import jakarta.servlet.http.Cookie
import org.springframework.mock.web.MockHttpServletRequest

class CookieBearerTokenResolverTest :
    DescribeSpec({
        val resolver = CookieBearerTokenResolver(testAuthProperties())

        describe("액세스 토큰 쿠키 해석") {
            it("액세스 토큰 쿠키 값을 bearer 토큰으로 사용한다") {
                val request = MockHttpServletRequest().apply {
                    setCookies(Cookie("access_token", "access-token"))
                }

                resolver.resolve(request) shouldBe "access-token"
            }

            it("액세스 토큰 쿠키가 없거나 비어 있으면 토큰을 반환하지 않는다") {
                val missing = MockHttpServletRequest().apply {
                    setCookies(Cookie("refresh_token", "refresh-token"))
                }
                val blank = MockHttpServletRequest().apply {
                    setCookies(Cookie("access_token", "   "))
                }

                resolver.resolve(missing).shouldBeNull()
                resolver.resolve(blank).shouldBeNull()
            }
        }
    })
