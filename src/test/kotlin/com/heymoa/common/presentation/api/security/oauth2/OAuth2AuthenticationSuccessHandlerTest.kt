package com.heymoa.common.presentation.api.security.oauth2

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.auth.application.IssueReauthProofService
import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.ResolveOAuthUserHandler
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.application.dto.ResolvedOAuthUser
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.common.presentation.api.security.ReauthProofCookies
import com.heymoa.shared.infra.AuthProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.web.util.UriComponentsBuilder
import java.net.URLDecoder
import java.sql.SQLException

class OAuth2AuthenticationSuccessHandlerTest :
    DescribeSpec({
        val oauth2LoginService = mockk<OAuth2LoginService>()
        val authCookieWriter = mockk<AuthCookieWriter>()
        val authProperties = mockk<AuthProperties>()
        val cookieRepository = mockk<HttpCookieOAuth2AuthorizationRequestRepository>()
        val desktopBrowser = mockk<DesktopBrowserAuthHandler>()
        val resolveUser = mockk<ResolveOAuthUserHandler>()
        val issueProof = mockk<IssueReauthProofService>()
        val reauthCookies = mockk<ReauthProofCookies>()
        val handler = OAuth2AuthenticationSuccessHandler(
            oauth2LoginService,
            authCookieWriter,
            authProperties,
            cookieRepository,
            desktopBrowser,
            resolveUser,
            issueProof,
            reauthCookies,
        )

        fun authentication(attributes: Map<String, Any>): OAuth2AuthenticationToken {
            val principal = DefaultOAuth2User(listOf(SimpleGrantedAuthority("ROLE_USER")), attributes, "sub")
            return OAuth2AuthenticationToken(principal, principal.authorities, "google")
        }

        val fullAttributes = mapOf(
            "sub" to "google-sub",
            "email" to "hong@example.com",
            "name" to "홍길동",
            "picture" to "https://img/hong.png",
        )

        beforeEach {
            clearMocks(oauth2LoginService, recordedCalls = true, answers = false)
            every { desktopBrowser.ticket(any()) } returns null
            every { oauth2LoginService(any()) } returns OAuth2LoginResult("access-token", "refresh-token", "user-id")
            every { authCookieWriter.createAccessTokenCookie(any()) } returns
                ResponseCookie.from("access_token", "access-token").path("/").build()
            every { authCookieWriter.createRefreshTokenCookie(any()) } returns
                ResponseCookie.from("refresh_token", "refresh-token").path("/").build()
            every { authProperties.google } returns
                AuthProperties.GoogleProperties("https://app.heymoa.com", "https://app.heymoa.com/login")
            every { cookieRepository.loadReturnTo(any()) } returns "/workspaces/1"
        }

        describe("재로그인 왕복이면(PRO-69)") {
            fun reauthRequest(startedBy: String?) = MockHttpServletRequest().apply {
                val attributes = buildMap {
                    put(ReauthAuthorizationRequestResolver.PURPOSE_ATTRIBUTE, "ACCOUNT_DELETION")
                    startedBy?.let { put(ReauthAuthorizationRequestResolver.USER_ATTRIBUTE, it) }
                }
                setAttribute(
                    HttpCookieOAuth2AuthorizationRequestRepository.DESKTOP_REQUEST_ATTRIBUTE,
                    OAuth2AuthorizationRequest.authorizationCode()
                        .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                        .clientId("c")
                        .attributes { it.putAll(attributes) }
                        .build(),
                )
            }

            it("세션을 새로 만들지 않고 증명 쿠키만 내린 뒤 reauth=ok 로 돌려보낸다") {
                every { issueProof(any()) } returns IssueReauthProofService.Outcome.Issued("proof")
                every { reauthCookies.issue("proof") } returns
                    ResponseCookie.from("reauth_proof", "proof").path("/").build()
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(reauthRequest("user-id"), response, authentication(fullAttributes))

                response.redirectedUrl shouldBe "https://app.heymoa.com/workspaces/1?reauth=ok"
                response.getHeaders(HttpHeaders.SET_COOKIE).joinToString() shouldContain "reauth_proof"
                response.redirectedUrl!!.contains("proof=") shouldBe false
                verify(exactly = 0) { oauth2LoginService(any()) }
            }

            it("시작한 사람이 없으면 증명을 만들지 않고 실패로 돌려보낸다") {
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(reauthRequest(null), response, authentication(fullAttributes))

                response.redirectedUrl shouldBe "https://app.heymoa.com/workspaces/1?reauth=failed&reason=not_signed_in"
                response.getHeaders(HttpHeaders.SET_COOKIE).size shouldBe 0
            }
        }

        describe("OAuth2 로그인이 성공하면") {
            it("returnTo를 붙인 콜백으로 리다이렉트하고 토큰 쿠키 2개를 심는다") {
                val request = MockHttpServletRequest()
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(request, response, authentication(fullAttributes))

                response.redirectedUrl shouldBe
                    "https://app.heymoa.com/auth/callback?returnTo=%2Fworkspaces%2F1"
                response.getHeaders(HttpHeaders.SET_COOKIE).size shouldBe 2
                response.getHeaders(HttpHeaders.SET_COOKIE).joinToString() shouldContain "access_token"
                response.getHeaders(HttpHeaders.SET_COOKIE).joinToString() shouldContain "refresh_token"
            }

            it("신규 가입이면 signup=1 한 개만 더 붙인다 — returnTo 는 그대로다") {
                every { oauth2LoginService(any()) } returns
                    OAuth2LoginResult("access-token", "refresh-token", "user-id", newUser = true)
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(MockHttpServletRequest(), response, authentication(fullAttributes))

                response.redirectedUrl shouldBe
                    "https://app.heymoa.com/auth/callback?returnTo=%2Fworkspaces%2F1&signup=1"
            }

            it("신규 가입이어도 데스크톱 로그인에는 붙이지 않는다") {
                every { desktopBrowser.ticket(any()) } returns "ticket"
                every { resolveUser.resolve(any()) } returns ResolvedOAuthUser("user-id", newUser = true)
                every { desktopBrowser.success("ticket", "user-id", any()) } returns
                    DesktopBrowserAuthHandler.Target("app.heymoa:/auth/callback?code=c&state=s", null)
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(MockHttpServletRequest(), response, authentication(fullAttributes))

                response.contentAsString.contains("signup") shouldBe false
            }

            it("쿼리를 품은 returnTo 를 잘리지 않게 인코딩해 붙인다 — web 콜백이 디코딩하면 원문이다") {
                val returnTo =
                    "/oauth/authorize?response_type=code&client_id=c1&redirect_uri=http%3A%2F%2F127.0.0.1%3A5%2Fcb" +
                        "&code_challenge=abc&state=s+1"
                every { cookieRepository.loadReturnTo(any()) } returns returnTo
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(MockHttpServletRequest(), response, authentication(fullAttributes))

                val callback = UriComponentsBuilder.fromUriString(requireNotNull(response.redirectedUrl)).build()
                callback.queryParams.keys shouldBe setOf("returnTo")
                URLDecoder.decode(callback.queryParams.getFirst("returnTo"), Charsets.UTF_8) shouldBe returnTo
            }

            it("파라미터가 하나인 기존 returnTo 는 디코딩하면 같은 값이다") {
                every { cookieRepository.loadReturnTo(any()) } returns "/invite?token=abc"
                val response = MockHttpServletResponse()

                handler.onAuthenticationSuccess(MockHttpServletRequest(), response, authentication(fullAttributes))

                val callback = UriComponentsBuilder.fromUriString(requireNotNull(response.redirectedUrl)).build()
                URLDecoder.decode(callback.queryParams.getFirst("returnTo"), Charsets.UTF_8) shouldBe
                    "/invite?token=abc"
            }

            it("provider·email·name을 로그인 커맨드로 전달한다") {
                val command = slot<OAuth2LoginCommand>()
                every { oauth2LoginService(capture(command)) } returns OAuth2LoginResult("a", "r", "user-id")

                handler.onAuthenticationSuccess(
                    MockHttpServletRequest(),
                    MockHttpServletResponse(),
                    authentication(fullAttributes),
                )

                command.captured.provider shouldBe AccountProvider.GOOGLE
                command.captured.email shouldBe "hong@example.com"
                command.captured.name shouldBe "홍길동"
            }
        }

        describe("Desktop 로그인이 성공하면") {
            it("브라우저 세션을 발급하지 않고 인증된 userId만 일회용 교환 흐름으로 보낸다") {
                every { desktopBrowser.ticket(any()) } returns "ticket"
                every { resolveUser.resolve(any()) } returns ResolvedOAuthUser("user-id", newUser = true)
                every { desktopBrowser.success("ticket", "user-id", any()) } returns
                    DesktopBrowserAuthHandler.Target("app.heymoa:/auth/callback?code=one-use&state=state", null)
                val response = MockHttpServletResponse()
                handler.onAuthenticationSuccess(MockHttpServletRequest(), response, authentication(fullAttributes))
                response.status shouldBe 200
                response.contentAsString.contains("app.heymoa:/auth/callback?code=one-use&amp;state=state") shouldBe
                    true
                response.getHeader("Cache-Control") shouldBe "no-store"
                response.getHeaders(HttpHeaders.SET_COOKIE).size shouldBe 0
                verify(exactly = 0) { oauth2LoginService(any()) }
            }
        }

        describe("클라이언트 IP를 판별할 때") {
            it("위조된 X-Forwarded-For 가 있어도 컨테이너가 복원한 remoteAddr 를 쓴다") {
                val command = slot<OAuth2LoginCommand>()
                every { oauth2LoginService(capture(command)) } returns OAuth2LoginResult("a", "r", "user-id")
                val request = MockHttpServletRequest().apply {
                    addHeader("X-Forwarded-For", "1.2.3.4, 10.0.0.1")
                    remoteAddr = "203.0.113.7"
                }

                handler.onAuthenticationSuccess(request, MockHttpServletResponse(), authentication(fullAttributes))

                command.captured.ipAddress shouldBe "203.0.113.7"
            }

            it("X-Forwarded-For가 없으면 remoteAddr를 쓴다") {
                val command = slot<OAuth2LoginCommand>()
                every { oauth2LoginService(capture(command)) } returns OAuth2LoginResult("a", "r", "user-id")
                val request = MockHttpServletRequest().apply { remoteAddr = "198.51.100.5" }

                handler.onAuthenticationSuccess(request, MockHttpServletResponse(), authentication(fullAttributes))

                command.captured.ipAddress shouldBe "198.51.100.5"
            }
        }

        describe("프로필 속성이 부족하면") {
            it("email이 없으면 예외를 던진다") {
                val attributes = mapOf<String, Any>("sub" to "google-sub", "name" to "홍길동")

                shouldThrow<IllegalArgumentException> {
                    handler.onAuthenticationSuccess(
                        MockHttpServletRequest(),
                        MockHttpServletResponse(),
                        authentication(attributes),
                    )
                }.message shouldBe "인증에 필요한 이메일이 없습니다."
            }

            it("name이 없으면 기본값 Anonymous User를 쓴다") {
                val command = slot<OAuth2LoginCommand>()
                every { oauth2LoginService(capture(command)) } returns OAuth2LoginResult("a", "r", "user-id")
                val attributes = mapOf<String, Any>("sub" to "google-sub", "email" to "hong@example.com")

                handler.onAuthenticationSuccess(
                    MockHttpServletRequest(),
                    MockHttpServletResponse(),
                    authentication(attributes),
                )

                command.captured.name shouldBe "Anonymous User"
            }
        }

        describe("OAuth 로그인 처리가 실패하면") {
            it("개인정보 없이 provider와 예외 종류를 로그에 남기고 예외를 다시 던진다") {
                val logger = LoggerFactory.getLogger(OAuth2AuthenticationSuccessHandler::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                every { oauth2LoginService(any()) } throws IllegalStateException("hong@example.com")

                try {
                    shouldThrow<IllegalStateException> {
                        handler.onAuthenticationSuccess(
                            MockHttpServletRequest("GET", "/login/oauth2/code/google"),
                            MockHttpServletResponse(),
                            authentication(fullAttributes),
                        )
                    }

                    appender.list.single().formattedMessage shouldContain
                        "provider=google, exception=IllegalStateException, method=GET, uri=/login/oauth2/code/google"
                    appender.list.single().formattedMessage.contains("hong@example.com") shouldBe false
                    appender.list.single().throwableProxy shouldBe null
                } finally {
                    logger.detachAppender(appender)
                }
            }

            it("DB 오류의 SQL 상태만 남기고 바인딩된 토큰과 개인정보는 로그에 싣지 않는다") {
                val logger = LoggerFactory.getLogger(OAuth2AuthenticationSuccessHandler::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                val failure = DataIntegrityViolationException(
                    "insert token=secret-refresh-token email=hong@example.com",
                    SQLException("secret-refresh-token", "22001"),
                )
                every { oauth2LoginService(any()) } throws failure

                try {
                    shouldThrow<DataIntegrityViolationException> {
                        handler.onAuthenticationSuccess(
                            MockHttpServletRequest("GET", "/v1/auth/oauth2/callback/google"),
                            MockHttpServletResponse(),
                            authentication(fullAttributes),
                        )
                    } shouldBe failure

                    val event = appender.list.single()
                    event.formattedMessage shouldContain "cause=SQLException, sqlState=22001"
                    event.formattedMessage.contains("secret-refresh-token") shouldBe false
                    event.formattedMessage.contains("hong@example.com") shouldBe false
                    event.throwableProxy shouldBe null
                } finally {
                    logger.detachAppender(appender)
                    appender.stop()
                }
            }
        }
    })
