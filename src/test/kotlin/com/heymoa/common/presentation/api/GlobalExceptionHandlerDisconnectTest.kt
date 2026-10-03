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

/**
 * ★ **브라우저가 끊은 것은 서버 고장이 아니다.** 그리고 끊김은 **응답 형식마다 다른 껍데기**를
 * 입고 온다.
 *
 * | 응답 | 캐치올에 닿는 타입 |
 * |---|---|
 * | SSE | `AsyncRequestNotUsableException` (컨테이너의 끊김 통지) |
 * | JSON | `HttpMessageNotWritableException` ← Jackson 3 가 `IOException` 을 `JacksonIOException` 으로 감싸고 Spring 7 컨버터가 다시 감싼다 |
 * | 바이트·문자열 | Tomcat 의 `ClientAbortException` 이 맨몸으로 |
 *
 * 타입별 핸들러로 쪼개면 하나를 놓친다 — 실제로 JSON 경로가 Boot 4 배포 뒤 ERROR 로 새어
 * `#alert` 를 울렸다(APP-662). 그래서 판정은 캐치올 맨 앞 **한 곳**이고, 원인 사슬을 타는
 * `DisconnectedClientHelper` 에 맡긴다.
 *
 * **전부 INFO 로 내리지는 않는다.** `AsyncRequestNotUsableException` 은 스프링이 세 자리에서
 * 던진다 — 끊김 통지, `ServletOutputStream` 쓰기 실패, 응답 오류. 원인이 끊김일 때만 INFO 다.
 * 그리고 `HttpMessageNotWritableException` 은 **진짜 직렬화 실패**(순환 참조·getter 예외)로도
 * 오므로, 끊김이 아니면 그렇게 읽히는 ERROR 여야 한다.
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

        fun request(method: String, uri: String) = MockHttpServletRequest(method, uri)

        /** SSE. 운영에서 실제로 오던 모양 — 컨테이너가 끊김을 통지하고, 뿌리는 broken pipe 다. */
        fun sseDisconnected() = AsyncRequestNotUsableException(
            "Servlet container error notification for disconnected client",
            IOException("Broken pipe"),
        )

        /** JSON. Boot 4 에서 오는 세 겹 — 실제 운영 알람의 모양이다. */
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
            // 스프링 헬퍼는 사슬 어디에든 `EOFException` 이라는 이름이 있으면 참이라고 한다.
            // 제외 목록은 네 가족뿐이라 SDK 예외 같은 것이 그 이름을 안고 오면 서버 쪽 실패가
            // 「클라이언트가 끊었다」로 접히고, 본문 없는 200 이 나가며 ERROR 는 한 줄도 안 남는다.
            val serverSide = IllegalStateException("S3 스트림을 다 못 읽었습니다", java.io.EOFException())

            it("★ 끊김으로 접지 않는다 — 조용한 삼킴이 시끄러운 소음보다 나쁘다") {
                val response = handler.handleException(serverSide, request("GET", "/v1/notes/n1/audio"))

                response.shouldNotBeNull().statusCode shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                appender.list[0].level shouldBe Level.ERROR
            }
        }
    })
