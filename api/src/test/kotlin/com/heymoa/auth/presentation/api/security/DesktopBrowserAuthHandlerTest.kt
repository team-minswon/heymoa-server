package com.heymoa.auth.presentation.api.security

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.application.dto.ToolConnectionStartResult
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.ToolProvider
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import tools.jackson.module.kotlin.jacksonObjectMapper

class DesktopBrowserAuthHandlerTest :
    DescribeSpec({
        val flows = mockk<DesktopAuthHandler>()
        val connections = mockk<StartToolConnectionService>()
        val requests = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())
        val handler = DesktopBrowserAuthHandler(flows, connections, requests)
        val ticket = "t".repeat(43)
        val state = "s".repeat(43)
        beforeEach { clearMocks(flows, connections) }
        fun callback(oauthState: String): MockHttpServletRequest {
            val request = OAuth2AuthorizationRequest.authorizationCode().authorizationUri("https://google.test")
                .clientId("client").redirectUri("https://api.test/callback").state("google-state").build()
            val response = MockHttpServletResponse()
            requests.saveAuthorizationRequest(
                request,
                MockHttpServletRequest().apply {
                    setParameter("desktopTicket", ticket)
                },
                response,
            )
            return MockHttpServletRequest().apply {
                setCookies(*response.cookies)
                setParameter("state", oauthState)
            }
        }
        describe("Desktop OAuth context") {
            it("저장된 Google state가 일치할 때만 Desktop ticket을 읽는다") {
                handler.ticket(callback("google-state")) shouldBe ticket
                handler.ticket(callback("forged-state")).shouldBeNull()
            }
            it("Spring이 OAuth cookie를 지운 뒤에도 같은 요청의 Desktop context를 유지한다") {
                val request = callback("google-state")
                requests.removeAuthorizationRequest(request, MockHttpServletResponse())
                handler.ticket(request) shouldBe ticket
            }
            it("일반 웹 callback에는 Desktop context가 없다") {
                handler.ticket(MockHttpServletRequest()).shouldBeNull()
            }
            it("로그인 성공은 session token 대신 고정 callback과 일회용 code만 전달한다") {
                every { flows.authenticate(ticket, "user") } returns
                    DesktopAuthHandler.BrowserResult(state, "one-use-code", null, null)
                handler.success(ticket, "user", MockHttpServletResponse()).url shouldBe
                    "app.heymoa:/auth/callback?state=$state&code=one-use-code"
                verify(exactly = 0) { connections(any(), any(), any(), any()) }
            }
            it("흐름에 저장된 언어를 완료 화면으로 넘긴다") {
                every { flows.authenticate(ticket, "user") } returns
                    DesktopAuthHandler.BrowserResult(state, "one-use-code", null, null, Language.EN)
                handler.success(ticket, "user", MockHttpServletResponse()).language shouldBe Language.EN
            }
            it("내부 인증 실패 메시지는 native callback에 노출하지 않는다") {
                every { flows.authenticate(ticket, "user") } throws IllegalStateException("secret-token-in-error")
                every { flows.fail(ticket) } returns DesktopAuthHandler.BrowserResult(state, null, null, null)
                handler.success(ticket, "user", MockHttpServletResponse()).url shouldBe
                    "app.heymoa:/auth/callback?state=$state&error=authentication_failed"
                verify(exactly = 0) { connections(any(), any(), any(), any()) }
            }
            it("provider 시작 실패는 nonce 쿠키 없이 앱에 일반 오류를 반환한다") {
                every { flows.authenticate(ticket, "user") } returns
                    DesktopAuthHandler.BrowserResult(state, null, "workspace", ToolProvider.LINEAR)
                every { connections("workspace", "user", ToolProvider.LINEAR, desktop = true) } throws
                    IllegalStateException("secret-provider-url-in-error")
                every { flows.fail(ticket) } returns
                    DesktopAuthHandler.BrowserResult(state, null, "workspace", ToolProvider.LINEAR)
                val response = MockHttpServletResponse()
                handler.success(ticket, "user", response).url shouldBe
                    "app.heymoa:/integrations/callback?state=$state&provider=LINEAR&status=error"
                response.getHeaders("Set-Cookie").isEmpty() shouldBe true
                verify(exactly = 0) { flows.awaitProvider(any(), any()) }
            }
            it("연결 callback은 naming authority 없는 고정 single-slash URI를 사용한다") {
                val result = DesktopAuthHandler.BrowserResult(state, null, "workspace", ToolProvider.LINEAR)
                DesktopBrowserAuthHandler.callback(result, "success") shouldBe
                    "app.heymoa:/integrations/callback?state=$state&provider=LINEAR&status=success"
            }
            it("같은 계정의 연결은 provider state와 nonce를 묶고 기존 OAuth로 보낸다") {
                every { flows.authenticate(ticket, "user") } returns
                    DesktopAuthHandler.BrowserResult(state, null, "workspace", ToolProvider.LINEAR)
                every { connections("workspace", "user", ToolProvider.LINEAR, desktop = true) } returns
                    ToolConnectionStartResult("https://linear.app/oauth/authorize?state=provider-state", "nonce")
                every { flows.awaitProvider(ticket, "provider-state") } returns Unit
                val response = MockHttpServletResponse()
                handler.success(ticket, "user", response).url shouldBe
                    "https://linear.app/oauth/authorize?state=provider-state"
                response.getHeader("Set-Cookie")!!.contains("integration_desktop_oauth_nonce_LINEAR=nonce") shouldBe
                    true
                response.getHeader("Set-Cookie")!!.contains("HttpOnly") shouldBe true
                verify(exactly = 1) { flows.awaitProvider(ticket, "provider-state") }
            }
        }
    })
