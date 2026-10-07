package com.heymoa.common.presentation.api.security.oauth2

import ch.qos.logback.classic.Level
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.log.LogCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.mockk
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error

/** 공급자 응답이 예외 메시지·cause 에 실려 와도 로그에 안 나온다. 두 갈래가 한 형태다(APP-861). */
class OAuth2AuthenticationFailureHandlerLogTest :
    DescribeSpec({
        val authProperties = mockk<AuthProperties>(relaxed = true)
        val handler =
            OAuth2AuthenticationFailureHandler(
                authProperties,
                mockk(relaxed = true),
                mockk<DesktopBrowserAuthHandler>(relaxed = true),
            )
        val request = MockHttpServletRequest("GET", "/login/oauth2/code/google")

        fun failureLines(exception: OAuth2AuthenticationException) =
            LogCapture(OAuth2AuthenticationFailureHandler::class)
                .use {
                    runCatching { handler.onAuthenticationFailure(request, MockHttpServletResponse(), exception) }
                    it.lines("OAuth2 인증 실패", Level.WARN)
                }

        describe("OAuth2 인증 실패는") {
            it("★ cause 가 있어도 스택·메시지 없이 코드와 예외 이름만 남긴다") {
                val lines = failureLines(
                    OAuth2AuthenticationException(
                        OAuth2Error("invalid_token_response"),
                        "provider-body-secret",
                        RuntimeException("access-token-secret"),
                    ),
                )

                lines shouldHaveSize 1
                lines[0] shouldContain "reason=invalid_token_response"
                lines[0] shouldContain "causeException=RuntimeException"
                lines[0] shouldNotContain "provider-body-secret"
                lines[0] shouldNotContain "access-token-secret"
            }

            it("cause 가 없는 동의 취소도 같은 형태다") {
                val lines = failureLines(OAuth2AuthenticationException(OAuth2Error("access_denied")))

                lines.single().substringBefore(", causeException") shouldBe
                    "OAuth2 인증 실패: uri=/login/oauth2/code/google, exception=OAuth2AuthenticationException, " +
                    "reason=access_denied"
            }
        }
    })
