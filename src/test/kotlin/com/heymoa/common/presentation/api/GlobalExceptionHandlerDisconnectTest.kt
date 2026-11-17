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
import org.apache.catalina.connector.ClientAbortException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.converter.HttpMessageNotWritableException
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.async.AsyncRequestNotUsableException
import tools.jackson.core.exc.JacksonIOException
import java.io.IOException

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

        fun request(method: String, uri: String) = MockHttpServletRequest(method, uri)

        fun sseDisconnected() = AsyncRequestNotUsableException(
            "Servlet container error notification for disconnected client",
            IOException("Broken pipe"),
        )

        fun jsonDisconnected() = HttpMessageNotWritableException(
            "Could not write JSON: Broken pipe",
            JacksonIOException.construct(IOException("Broken pipe")),
        )

        describe("끊긴 것이 확실하면 — 어떤 껍데기든") {
            listOf(
                "SSE 의 AsyncRequestNotUsableException" to sseDisconnected(),
                "JSON 의 HttpMessageNotWritableException" to jsonDisconnected(),
                "맨몸의 ClientAbortException" to ClientAbortException(IOException("Connection reset by peer")),
            ).forEach { (shape, exception) ->
                describe(shape) {
                    it("★ ERROR 가 아니라 INFO 로 남는다 — 오류율이 탭 닫기를 세면 안 된다") {
                        handler.handleException(exception, request("GET", "/v1/notes/n1/summary"))

                        appender.list shouldHaveSize 1
                        appender.list[0].level shouldBe Level.INFO
                    }

                    it("★ 스택을 안 붙인다 — 매번 같고 아무것도 안 말한다") {
                        handler.handleException(exception, request("GET", "/v1/notes/n1/summary"))

                        appender.list[0].throwableProxy.shouldBeNull()
                    }

                    it("★ 본문을 안 만든다 — 죽은 소켓에 500 봉투를 쓸 곳이 없다") {
                        handler.handleException(exception, request("GET", "/v1/notes/n1/summary")).shouldBeNull()
                    }
                }
            }

            it("어느 요청인지와 왜인지는 남긴다 — 「끊겼다」로 닫으면 프록시 타임아웃과 탭 닫기를 못 가른다") {
                handler.handleException(jsonDisconnected(), request("GET", "/v1/notes/n1/meeting-review"))

                val message = appender.list[0].formattedMessage
                message shouldContain "method=GET"
                message shouldContain "uri=/v1/notes/n1/meeting-review"
                message shouldContain "reason=broken_pipe"
            }
        }

        describe("끊긴 것인지 모르면") {
            it("★ AsyncRequestNotUsable 의 원인이 끊김이 아니면 WARN 으로 — 모르는 것을 안다고 적으면 다음 사람이 속는다") {
                val unknown = AsyncRequestNotUsableException(
                    "ServletOutputStream failed to write",
                    IllegalStateException("응답이 이미 커밋됐습니다"),
                )

                handler.handleException(unknown, request("POST", "/v1/agent-chats/c1/messages")).shouldBeNull()

                appender.list shouldHaveSize 1
                appender.list[0].level shouldBe Level.WARN
                appender.list[0].throwableProxy.shouldBeNull()
                appender.list[0].formattedMessage shouldContain "exception=AsyncRequestNotUsableException"
                appender.list[0].formattedMessage shouldContain "causeException=IllegalStateException"
            }

            it("원인이 아예 없어도 WARN 이다") {
                handler.handleException(AsyncRequestNotUsableException("response errors"), request("POST", "/v1/x"))

                appender.list[0].level shouldBe Level.WARN
            }
        }

        describe("진짜 직렬화 실패는") {
            val broken = HttpMessageNotWritableException(
                "Could not write JSON: getter 가 던졌다",
                IllegalStateException("getter 가 던졌다"),
            )

            it("★ 여전히 ERROR + 500 이다 — 우리 버그다") {
                val response = handler.handleException(broken, request("GET", "/v1/notes/n1"))

                response.shouldNotBeNull().statusCode shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                appender.list[0].level shouldBe Level.ERROR
                appender.list[0].throwableProxy.shouldNotBeNull()
            }

            it("로그에 「직렬화」가 있어 「Exception: null」로 묻히지 않는다") {
                handler.handleException(broken, request("GET", "/v1/notes/n1"))

                appender.list[0].formattedMessage shouldContain "직렬화"
                appender.list[0].formattedMessage shouldContain "exception=HttpMessageNotWritableException"
            }
        }

        describe("서버 쪽 스트림 실패가 끊김 이름을 안고 와도") {
            val serverSide = IllegalStateException("S3 스트림을 다 못 읽었습니다", java.io.EOFException())

            it("★ 끊김으로 접지 않는다 — 조용한 삼킴이 시끄러운 소음보다 나쁘다") {
                val response = handler.handleException(serverSide, request("GET", "/v1/notes/n1/audio"))

                response.shouldNotBeNull().statusCode shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                appender.list[0].level shouldBe Level.ERROR
            }
        }
    })
