package com.heymoa.integration.presentation.api

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.integration.infra.OAuthStateCodec
import com.heymoa.integration.integrationProperties
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.infra.IntegrationProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.slf4j.LoggerFactory
import org.springframework.dao.QueryTimeoutException
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class IntegrationControllerLogTest :
    DescribeSpec({
        val properties =
            mockk<IntegrationProperties> { every { webRedirectUri } returns "https://web.test/integrations" }
        val controller =
            IntegrationController(
                mockk(),
                mockk(),
                mockk(),
                mockk(),
                properties,
                mockk(relaxed = true),
                mockk(relaxed = true),
                "https://api.test",
            )

        describe("콜백이 실패하면") {
            listOf(false, true).forEach { infrastructure ->
                it("Desktop preclaim의 ${if (infrastructure) "DB 장애" else "예상된 flow 거절"}는 안전하게 구분합니다") {
                    val config = integrationProperties()
                    val states = OAuthStateHandler(OAuthStateCodec(config, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)))
                    val issued = states.issueDesktop("workspace", "user", ToolProvider.LINEAR)
                    val flows = mockk<DesktopConnectionPort>()
                    val complete = mockk<CompleteToolConnectionService>()
                    every { flows.claimProvider(issued.state, ToolProvider.LINEAR) } throws if (infrastructure) {
                        QueryTimeoutException("private-database-message", RuntimeException("private-stack-message"))
                    } else {
                        InvalidDesktopAuthException()
                    }
                    val callback =
                        IntegrationController(
                            mockk(),
                            complete,
                            mockk(),
                            mockk(),
                            config,
                            flows,
                            states,
                            "https://api.test",
                        )
                    val request = MockHttpServletRequest().apply {
                        setCookies(Cookie("integration_desktop_oauth_nonce_LINEAR", issued.nonce))
                    }
                    val logger = LoggerFactory.getLogger(IntegrationController::class.java) as Logger
                    val appender = ListAppender<ILoggingEvent>().apply { start() }
                    logger.addAppender(appender)
                    try {
                        val result = callback.callback("LINEAR", "private-code", issued.state, null, request)
                        result.headers.location.toString() shouldBe config.webRedirectUri
                        verify(exactly = 0) { complete(any(), any(), any()) }
                    } finally {
                        logger.detachAppender(appender)
                    }
                    if (infrastructure) {
                        val event = appender.list.single()
                        event.level shouldBe Level.WARN
                        event.throwableProxy shouldBe null
                        event.formattedMessage shouldContain "operation=claim_provider"
                        event.formattedMessage shouldContain "provider=LINEAR"
                        event.formattedMessage shouldContain "exception=QueryTimeoutException"
                        listOf(
                            issued.state,
                            issued.nonce,
                            "private-code",
                            "private-database-message",
                            "private-stack-message",
                        )
                            .forEach { event.formattedMessage shouldNotContain it }
                    } else {
                        appender.list.any { it.level == Level.WARN } shouldBe false
                    }
                }
            }

            it("provider 가 보낸 오류 문자열과 경로의 원문을 로그에 싣지 않는다") {
                val logger = LoggerFactory.getLogger(IntegrationController::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                try {
                    controller.callback("evil\nprovider", null, null, "secret-provider-error", MockHttpServletRequest())
                } finally {
                    logger.detachAppender(appender)
                }

                val event = appender.list.single()
                event.level shouldBe Level.WARN
                event.throwableProxy shouldBe null
                event.formattedMessage shouldContain "exception=IllegalArgumentException"
                event.formattedMessage shouldNotContain "secret-provider-error"
                event.formattedMessage shouldNotContain "evil"
            }
        }
    })
