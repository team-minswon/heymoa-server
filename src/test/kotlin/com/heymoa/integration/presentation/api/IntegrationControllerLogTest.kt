package com.heymoa.integration.presentation.api

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.integration.infra.IntegrationProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockHttpServletRequest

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
