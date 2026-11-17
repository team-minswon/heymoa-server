package com.heymoa.common.presentation.api

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.net.Socket
import java.time.Duration

/** Jackson 3·Spring 7 이 끊김을 감싸는 사슬은 버전마다 바뀌어 진짜 Tomcat 소켓으로 봅니다. MockMvc 는 소켓이 없어 못 잽니다. */
class GlobalExceptionHandlerApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
    private lateinit var appender: ListAppender<ILoggingEvent>

    /** `ListAppender.list` 는 맨 `ArrayList` 라 톰캣 워커가 쓰는 동안 읽으면 `ConcurrentModificationException` 이 납니다. */
    private class SynchronizedListAppender : ListAppender<ILoggingEvent>() {
        init {
            list = java.util.Collections.synchronizedList(mutableListOf())
        }
    }

    @BeforeEach
    fun attachAppender() {
        appender = SynchronizedListAppender().apply { start() }
        logger.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        logger.detachAppender(appender)
    }

    @Test
    fun `응답을 쓰는 도중 클라이언트가 끊으면 ERROR 가 아니라 INFO 한 줄이다`() {
        val user = fixtures.user("끊는 사용자")

        Socket("127.0.0.1", port).use { socket ->
            socket.getOutputStream().write(
                (
                    "GET /v1/test/large-json HTTP/1.1\r\n" +
                        "Host: 127.0.0.1\r\n" +
                        "Cookie: ${cookieName()}=${accessToken(user)}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(),
            )
            socket.getOutputStream().flush()
            val input = socket.getInputStream()
            val statusLine = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1 || b == '\n'.code) break
                statusLine.append(b.toChar())
            }
            assertThat(statusLine.toString()).startsWith("HTTP/1.1 200")
            socket.setSoLinger(true, 0)
        }

        await().atMost(Duration.ofSeconds(10)).untilAsserted {
            val events = appender.list.toList()
            val errors = events.filter { it.level == Level.ERROR }
            assertThat(errors)
                .withFailMessage("끊김이 ERROR 로 새었습니다: %s", errors.map { it.formattedMessage })
                .isEmpty()
            val info = events.filter { it.level == Level.INFO }
            assertThat(info).isNotEmpty()
            assertThat(info.first().formattedMessage).contains("method=GET", "uri=/v1/test/large-json")
            assertThat(
                info.first().formattedMessage,
            ).containsAnyOf("reason=broken_pipe", "reason=connection_reset_by_peer")
            assertThat(info.first().throwableProxy).isNull()
        }
    }
}
