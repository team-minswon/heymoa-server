package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.ResolveOAuthUserHandler
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.shared.infra.AuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.springframework.http.ResponseCookie
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import tools.jackson.module.kotlin.jacksonObjectMapper

class ConcurrentOAuthFlowTest :
    DescribeSpec({
        val repository = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())
        val flows = mockk<DesktopAuthHandler>()
        val login = mockk<OAuth2LoginService>()
        val user = mockk<ResolveOAuthUserHandler>()
        val properties = mockk<AuthProperties>()
        val cookies = mockk<AuthCookieWriter>()
        val desktop = DesktopBrowserAuthHandler(flows, mockk<StartToolConnectionService>(), repository)
        val success =
            OAuth2AuthenticationSuccessHandler(login, cookies, properties, repository, desktop, user, mockk(), mockk())
        val failure = OAuth2AuthenticationFailureHandler(properties, repository, desktop)
        val ticket = "t".repeat(43)
        val nativeState = "n".repeat(43)
        val principal = DefaultOAuth2User(
            listOf(SimpleGrantedAuthority("ROLE_USER")),
            mapOf("sub" to "google-user", "email" to "user@example.test"),
            "sub",
        )
        val authentication = OAuth2AuthenticationToken(principal, principal.authorities, "google")
        beforeEach {
            clearMocks(flows, login, user)
            every { properties.google } returns
                AuthProperties.GoogleProperties("https://web.test", "https://web.test/login")
            every { cookies.createAccessTokenCookie(any()) } returns
                ResponseCookie.from("access_token", "access").build()
            every { cookies.createRefreshTokenCookie(any()) } returns
                ResponseCookie.from("refresh_token", "refresh").build()
            every { login(any()) } returns OAuth2LoginResult("access", "refresh", "user")
            every { user.resolve(any()) } returns
                com.heymoa.auth.application.dto.ResolvedOAuthUser("user", newUser = false)
            every { flows.authenticate(ticket, "user") } returns
                DesktopAuthHandler.BrowserResult(nativeState, "code", null, null)
        }
        fun saved(state: String, app: Boolean): Array<Cookie> {
            val authorization = OAuth2AuthorizationRequest.authorizationCode().authorizationUri("https://google.test")
                .clientId("client").redirectUri("https://api.test/callback").state(state).build()
            val request = MockHttpServletRequest().apply {
                if (app) setParameter("desktopTicket", ticket)
                setParameter("returnTo", "/workspaces/1")
            }
            val response = MockHttpServletResponse()
            repository.saveAuthorizationRequest(authorization, request, response)
            return response.cookies
        }
        fun applyCookies(jar: MutableMap<String, Cookie>, response: MockHttpServletResponse) {
            response.cookies.forEach { cookie ->
                if (cookie.maxAge == 0) jar.remove(cookie.name) else jar[cookie.name] = cookie
            }
        }
        fun callback(state: String, jar: MutableMap<String, Cookie>) = MockHttpServletRequest().apply {
            setCookies(*jar.values.toTypedArray())
            setParameter("state", state)
        }
        fun complete(state: String, jar: MutableMap<String, Cookie>): MockHttpServletResponse {
            val request = callback(state, jar)
            val response = MockHttpServletResponse()
            // 실제 OAuth2LoginAuthenticationFilter는 AuthenticationManager보다 먼저 제거한다.
            repository.removeAuthorizationRequest(request, response)
            success.onAuthenticationSuccess(request, response, authentication)
            applyCookies(jar, response)
            return response
        }
        describe("웹과 Desktop의 Google OAuth가 겹칠 때") {
            listOf(true, false).flatMap { startedWebFirst -> listOf(true, false).map { startedWebFirst to it } }
                .forEach { (webFirst, callbackWebFirst) ->
                    it("웹 먼저 시작=$webFirst, 웹 먼저 callback=$callbackWebFirst 에서 두 흐름이 독립적이다") {
                        val first = saved(if (webFirst) "web-state" else "desktop-state", !webFirst)
                        val second = saved(if (webFirst) "desktop-state" else "web-state", webFirst)
                        val jar = (first + second).associateBy { it.name }.toMutableMap()
                        val (web, app) = if (callbackWebFirst) {
                            complete("web-state", jar) to complete("desktop-state", jar)
                        } else {
                            val native = complete("desktop-state", jar)
                            complete("web-state", jar) to native
                        }
                        app.status shouldBe 200
                        app.contentAsString.contains(
                            "app.heymoa:/auth/callback?state=$nativeState&amp;code=code",
                        ) shouldBe
                            true
                        app.cookies.map { it.name } shouldBe listOf("oauth2_desktop_auth_request")
                        app.getHeaders("Set-Cookie").none { it.startsWith("access_token=") } shouldBe true
                        web.redirectedUrl shouldBe "https://web.test/auth/callback?returnTo=%2Fworkspaces%2F1"
                        web.cookies.filter { it.name.startsWith("oauth2_") }.map { it.name }.toSet() shouldBe
                            setOf("oauth2_auth_request", "oauth2_return_to")
                        verify(exactly = 1) { login(any()) }
                        verify(exactly = 1) { flows.authenticate(ticket, "user") }
                    }
                }
            it("Desktop 동의 취소의 두 번 제거는 진행 중인 웹 요청과 returnTo를 보존한다") {
                val jar = (saved("web-state", false) + saved("desktop-state", true)).associateBy {
                    it.name
                }.toMutableMap()
                every { flows.fail(ticket) } returns DesktopAuthHandler.BrowserResult(nativeState, null, null, null)
                val request = callback("desktop-state", jar)
                val response = MockHttpServletResponse()
                repository.removeAuthorizationRequest(request, response)
                failure.onAuthenticationFailure(
                    request,
                    response,
                    OAuth2AuthenticationException(OAuth2Error("access_denied")),
                )
                response.status shouldBe 200
                response.contentAsString.contains(
                    "app.heymoa:/auth/callback?state=$nativeState&amp;error=authentication_failed",
                ) shouldBe
                    true
                response.cookies.map { it.name }.toSet() shouldBe setOf("oauth2_desktop_auth_request")
                applyCookies(jar, response)
                complete("web-state", jar).redirectedUrl shouldBe
                    "https://web.test/auth/callback?returnTo=%2Fworkspaces%2F1"
            }

            it("위조 또는 이전 state는 filter와 failure의 두 번 제거에서도 활성 요청을 보존한다") {
                val jar = (saved("web-state", false) + saved("desktop-state", true)).associateBy {
                    it.name
                }.toMutableMap()
                val request = callback("wrong-state", jar)
                val response = MockHttpServletResponse()
                repository.removeAuthorizationRequest(request, response) shouldBe null
                failure.onAuthenticationFailure(
                    request,
                    response,
                    OAuth2AuthenticationException(OAuth2Error("invalid_state")),
                )
                response.cookies.size shouldBe 0
                verify(exactly = 0) { flows.fail(any()) }
                complete("web-state", jar).redirectedUrl shouldBe
                    "https://web.test/auth/callback?returnTo=%2Fworkspaces%2F1"
                complete("desktop-state", jar).contentAsString.contains(
                    "app.heymoa:/auth/callback?state=$nativeState&amp;code=code",
                ) shouldBe true
            }
        }
    })
