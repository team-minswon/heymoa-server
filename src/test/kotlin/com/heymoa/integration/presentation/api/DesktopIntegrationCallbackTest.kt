package com.heymoa.integration.presentation.api

import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.integration.infra.OAuthStateCodec
import com.heymoa.integration.integrationProperties
import com.heymoa.shared.domain.ToolProvider
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class DesktopIntegrationCallbackTest :
    DescribeSpec({
        val properties = integrationProperties()
        val clock = Clock.fixed(Instant.parse("2026-10-05T00:00:00Z"), ZoneOffset.UTC)
        val states = OAuthStateHandler(OAuthStateCodec(properties, clock))
        val flows = mockk<DesktopConnectionPort>()
        val complete = mockk<CompleteToolConnectionService>()
        val controller = IntegrationController(
            mockk(),
            complete,
            mockk(),
            mockk(),
            properties,
            flows,
            states,
            "https://api.test",
        )
        beforeEach { clearMocks(flows, complete) }
        fun request(nonce: String, desktop: Boolean = true) = MockHttpServletRequest().apply {
            setCookies(Cookie("integration_${if (desktop) "desktop_" else ""}oauth_nonce_LINEAR", nonce))
        }
        describe("Desktop provider callback") {
            listOf("없는", "거부된").forEach { reason ->
                it("flow가 $reason 경우에도 일반 웹 연결로 넘어가지 않는다") {
                    val issued = states.issueDesktop("workspace", "user", ToolProvider.LINEAR)
                    if (reason == "없는") {
                        every { flows.claimProvider(issued.state, ToolProvider.LINEAR) } returns null
                    } else {
                        every { flows.claimProvider(issued.state, ToolProvider.LINEAR) } throws
                            InvalidDesktopAuthException()
                    }
                    val result = controller.callback("LINEAR", "code", issued.state, null, request(issued.nonce))
                    result.headers.location.toString() shouldBe properties.webRedirectUri
                    verify(exactly = 0) { complete(any(), any(), any()) }
                }
            }
            it("nonce가 다르면 Desktop flow를 소비하지 않는다") {
                val issued = states.issueDesktop("workspace", "user", ToolProvider.LINEAR)
                controller.callback("LINEAR", "code", issued.state, null, request("wrong"))
                verify(exactly = 0) { flows.claimProvider(any(), any()) }
                verify(exactly = 0) { complete(any(), any(), any()) }
            }
            it("Desktop state는 웹 nonce 쿠키가 일치해도 채널을 바꾸지 않는다") {
                val issued = states.issueDesktop("workspace", "user", ToolProvider.LINEAR)
                val result = controller.callback(
                    "LINEAR",
                    "code",
                    issued.state,
                    null,
                    request(issued.nonce, desktop = false),
                )
                result.headers["Set-Cookie"].isNullOrEmpty() shouldBe true
                verify(exactly = 0) { flows.claimProvider(any(), any()) }
                verify(exactly = 0) { complete(any(), any(), any()) }
            }
            it("일반 웹 state는 기존 연결 서비스에서 처리한다") {
                val issued = states.issue("workspace", "user", ToolProvider.LINEAR)
                every { complete(issued.state, issued.nonce, "code") } returns ToolProvider.LINEAR
                val result = controller.callback(
                    "LINEAR",
                    "code",
                    issued.state,
                    null,
                    request(issued.nonce, desktop = false),
                )
                result.headers.location.toString() shouldBe
                    "${properties.webRedirectUri}?provider=LINEAR&status=connected"
                verify(exactly = 0) { flows.claimProvider(any(), any()) }
                verify(exactly = 1) { complete(issued.state, issued.nonce, "code") }
            }
        }
    })
