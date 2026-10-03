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

/**
 * 단위 검사는 예외를 손으로 만들어 넣는다. 여기는 **진짜 Tomcat** 에 소켓으로 붙어 상태줄만 읽고
 * 끊는다 — Jackson 3 가 `IOException` 을 무엇으로 감싸고 Spring 7 컨버터가 그것을 다시 무엇으로
 * 감싸는지는 버전이 바뀌면 같이 바뀌므로, 손으로 만든 사슬이 아니라 실제 사슬로 본다.
 *
 * MockMvc 로는 못 잰다. 소켓이 없어 끊을 것이 없다.
 */
class GlobalExceptionHandlerApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
    private lateinit var appender: ListAppender<ILoggingEvent>

    /**
     * `ListAppender.list` 는 맨 `ArrayList` 다. 톰캣 워커가 쓰고 검사 스레드가 읽으므로 그대로
     * 쓰면 `ConcurrentModificationException` 이 나고, 쓴 것이 보인다는 보장도 없다.
     */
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
            // 상태줄만 읽는다. 서버는 아직 본문 수 MB 를 쓰는 중이다.
            val input = socket.getInputStream()
            val statusLine = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1 || b == '\n'.code) break
                statusLine.append(b.toChar())
            }
            assertThat(statusLine.toString()).startsWith("HTTP/1.1 200")
            // RST 로 닫는다. 서버의 다음 write 가 확실히 실패한다.
            socket.setSoLinger(true, 0)
        }

        // 이 리스트는 톰캣 워커가 쓰고 검사 스레드가 읽는다. 사본을 떠서 보고, 단언을 전부
        // `untilAsserted` 안에 둔다 — 밖에 두면 워커가 아직 쓰는 중에 훑어 CME 가 난다.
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
