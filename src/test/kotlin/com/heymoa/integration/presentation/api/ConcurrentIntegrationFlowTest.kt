package com.heymoa.integration.presentation.api

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.application.dto.DesktopConnectionClaim
import com.heymoa.integration.application.dto.ToolConnectionStartResult
import com.heymoa.integration.infra.OAuthStateCodec
import com.heymoa.integration.integrationProperties
import com.heymoa.shared.domain.ToolProvider
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.http.Cookie
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ConcurrentIntegrationFlowTest :
    DescribeSpec({
        val properties = integrationProperties()
        val states = OAuthStateHandler(OAuthStateCodec(properties, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)))
        ToolProvider.entries.forEach { provider ->
            listOf(false, true).forEach { desktopFirst ->
                it("$provider 웹과 Desktop 연동은 ${if (desktopFirst) "Desktop" else "웹"}을 먼저 시작해도 함께 완료한다") {
                    val webState = states.issue("workspace", "user", provider)
                    val desktopState = states.issueDesktop("workspace", "user", provider)
                    val starts = mockk<StartToolConnectionService>()
                    val complete = mockk<CompleteToolConnectionService>()
                    val flows = mockk<DesktopAuthHandler>()
                    val nativeResult = DesktopAuthHandler.BrowserResult("native-state", null, "workspace", provider)
                    val port = mockk<DesktopConnectionPort>()
                    every { starts("workspace", "user", provider, false) } returns
                        ToolConnectionStartResult("https://provider.test?state=${webState.state}", webState.nonce)
                    every { starts("workspace", "user", provider, true) } returns
                        ToolConnectionStartResult(
                            "https://provider.test?state=${desktopState.state}",
                            desktopState.nonce,
                        )
                    every { flows.authenticate("ticket", "user") } returns nativeResult
                    every { flows.awaitProvider("ticket", desktopState.state) } returns Unit
                    every { port.claimProvider(desktopState.state, provider) } returns
                        DesktopConnectionClaim("native-state", provider)
                    // 실제 서명/nonce 검증을 통과해야 provider 연결을 완료한 것으로 취급한다.
                    every { complete(any(), any(), "code") } answers {
                        states.verify(firstArg(), secondArg()).provider
                    }
                    val controller =
                        IntegrationController(
                            starts,
                            complete,
                            mockk(),
                            mockk(),
                            properties,
                            port,
                            states,
                            "https://api.test",
                        )
                    val browser =
                        DesktopBrowserAuthHandler(
                            flows,
                            starts,
                            mockk<HttpCookieOAuth2AuthorizationRequestRepository>(),
                        )
                    val cookies = mutableMapOf<String, String>()
                    fun applyCookies(headers: List<String>) {
                        headers.forEach { header ->
                            val name = header.substringBefore("=")
                            if (header.contains("Max-Age=0")) {
                                cookies.remove(name)
                            } else {
                                cookies[name] = header.substringAfter("=").substringBefore(";")
                            }
                        }
                    }
                    val channels = if (desktopFirst) listOf(true, false) else listOf(false, true)
                    channels.forEach { desktop ->
                        if (desktop) {
                            val response = MockHttpServletResponse()
                            browser.success("ticket", "user", response)
                            applyCookies(response.getHeaders(HttpHeaders.SET_COOKIE))
                        } else {
                            applyCookies(
                                controller.authorize(
                                    UserPrincipal("user"),
                                    "workspace",
                                    provider.name,
                                ).headers[HttpHeaders.SET_COOKIE].orEmpty(),
                            )
                        }
                    }
                    channels.forEach { desktop ->
                        val request = MockHttpServletRequest().apply {
                            setCookies(*cookies.map { Cookie(it.key, it.value) }.toTypedArray())
                        }
                        val result = controller.callback(
                            provider.name,
                            "code",
                            if (desktop) desktopState.state else webState.state,
                            null,
                            request,
                        )
                        result.headers.location.toString() shouldBe if (desktop) {
                            "app.heymoa:/integrations/callback?state=native-state&provider=$provider&status=success"
                        } else {
                            "${properties.webRedirectUri}?provider=$provider&status=connected"
                        }
                        applyCookies(result.headers[HttpHeaders.SET_COOKIE].orEmpty())
                    }
                    cookies.isEmpty() shouldBe true
                }
            }
        }
    })
