package com.heymoa.common.presentation.api

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.web.context.request.async.AsyncRequestNotUsableException
import java.io.IOException

/**
 * ★ **브라우저가 끊은 것은 서버 고장이 아니다.**
 *
 * SSE 스트림은 정상적으로도 끊긴다 — 탭을 닫고, 대화를 갈아 끼우고, 40초 유휴 타이머가
 * 끊고 다시 붙는다(web 의 `IDLE_TIMEOUT_MS`). 그것이 전부 캐치올(`Exception::class`)로
 * 떨어져 스택째 ERROR 로 찍혔고, **6시간 동안 이 서비스의 ERROR 는 그것이 전부였다.**
 * 오류율이 「사람이 탭을 몇 번 닫았나」를 재고 있었다.
 *
 * **그렇다고 전부 INFO 로 내리지는 않는다.** `AsyncRequestNotUsableException` 은 스프링이
 * 세 자리에서 던진다 — 컨테이너의 끊김 통지, `ServletOutputStream` 쓰기 실패, 응답 오류.
 * 「더 쓸 수 없다」는 공통이지만 「사람이 탭을 닫았다」는 그중 하나다. 원인이 확실할 때만
 * 그렇게 적고, 아니면 WARN 으로 남겨 눈에 띄게 둔다.
 */
class GlobalExceptionHandlerDisconnectTest :
    DescribeSpec({
        val handler = GlobalExceptionHandler()
        val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
        lateinit var appender: ListAppender<ILoggingEvent>

        beforeTest {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        fun request(uri: String): HttpServletRequest = mockk {
            every { requestURI } returns uri
            every { method } returns "POST"
        }

        /** 운영에서 실제로 오던 모양. 컨테이너가 끊김을 통지하고, 뿌리는 broken pipe 다. */
        fun disconnected() = AsyncRequestNotUsableException(
            "Servlet container error notification for disconnected client",
            IOException("Broken pipe"),
        )

        describe("끊긴 것이 확실하면") {
            it("★ ERROR 가 아니라 INFO 로 남는다 — 오류율이 탭 닫기를 세면 안 된다") {
                handler.handleAsyncRequestNotUsable(disconnected(), request("/v1/agent-chats/c1/messages"))

                appender.list shouldHaveSize 1
                appender.list[0].level shouldBe Level.INFO
            }

            it("★ 스택을 안 붙인다 — 45줄이 매번 같고 아무것도 안 말한다") {
                handler.handleAsyncRequestNotUsable(disconnected(), request("/v1/agent-chats/c1/messages"))

                appender.list[0].throwableProxy.shouldBeNull()
            }

            it("어느 스트림인지와 왜인지는 남긴다") {
                handler.handleAsyncRequestNotUsable(disconnected(), request("/v1/agent-chats/c1/events"))

                val message = appender.list[0].formattedMessage
                message shouldContain "/v1/agent-chats/c1/events"
                message shouldContain "POST"
                // **원인을 그대로 싣는다.** 「끊겼다」로 문장을 닫아 버리면 다음 사람이
                // 프록시 타임아웃과 탭 닫기를 못 가른다.
                message shouldContain "Broken pipe"
            }

            it("★ 본문을 안 만든다 — 죽은 `text/event-stream` 응답에 쓸 곳이 없다") {
                // 캐치올에 맡기면 `AppResponse` 를 그 위에 쓰려다 실패해서
                // `HttpMessageNotWritableException` 이 WARN 으로 한 줄 더 붙었다.
                // 반환형이 `Unit` 이면 스프링이 「응답은 이미 처리됐다」로 보고 아무것도 안 쓴다.
                val returned: Any? =
                    handler.handleAsyncRequestNotUsable(
                        disconnected(),
                        request("/v1/agent-chats/c1/messages"),
                    )

                returned shouldBe Unit
            }
        }

        describe("끊긴 것인지 모르면") {
            it("★ WARN 으로 스택째 남긴다 — 모르는 것을 안다고 적으면 다음 사람이 속는다") {
                // 같은 예외 타입이지만 뿌리가 다르다. 스프링은 타입만 보고 「끊김」으로 치는데,
                // 그 자리에는 `ServletOutputStream` 쓰기 실패와 응답 오류도 같이 온다.
                val unknown =
                    AsyncRequestNotUsableException(
                        "ServletOutputStream failed to write",
                        IllegalStateException("응답이 이미 커밋됐습니다"),
                    )

                handler.handleAsyncRequestNotUsable(unknown, request("/v1/agent-chats/c1/messages"))

                appender.list shouldHaveSize 1
                appender.list[0].level shouldBe Level.WARN
                appender.list[0].throwableProxy.shouldNotBeNull()
            }

            it("원인이 아예 없어도 WARN 이다") {
                val bare = AsyncRequestNotUsableException("response errors")

                handler.handleAsyncRequestNotUsable(bare, request("/v1/agent-chats/c1/messages"))

                appender.list[0].level shouldBe Level.WARN
            }
        }
    })
