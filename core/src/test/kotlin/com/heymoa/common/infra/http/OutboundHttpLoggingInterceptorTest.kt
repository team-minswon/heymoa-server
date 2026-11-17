package com.heymoa.common.infra.http

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpResponse
import java.io.IOException
import java.net.URI

class OutboundHttpLoggingInterceptorTest :
    DescribeSpec({
        val interceptor = OutboundHttpLoggingInterceptor(OutboundCallMetrics(SimpleMeterRegistry()))
        val logger = LoggerFactory.getLogger(OutboundHttpLoggingInterceptor::class.java) as Logger
        lateinit var appender: ListAppender<ILoggingEvent>

        beforeTest {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        fun request(uri: String): HttpRequest = mockk {
            every { this@mockk.uri } returns URI(uri)
            every { method } returns HttpMethod.POST
        }

        fun execution(status: HttpStatus): ClientHttpRequestExecution = mockk {
            every { execute(any(), any()) } returns mockk<ClientHttpResponse> {
                every { statusCode } returns status
                every { headers } returns HttpHeaders()
            }
        }

        fun messages() = appender.list.map { it.formattedMessage }

        describe("외부 호출 경계는") {
            it("나갈 때와 응답 수신 때 각각 남는다") {
                interceptor.intercept(
                    request("http://ai.internal:8000/internal/v1/analyses"),
                    byteArrayOf(),
                    execution(HttpStatus.ACCEPTED),
                )

                messages() shouldHaveSize 2
                messages()[0] shouldContain "외부 호출 시작"
                messages()[1] shouldContain "외부 호출 응답 수신"
                appender.list.all { it.level == Level.INFO } shouldBe true
            }

            it("상태 코드와 소요 시간을 남긴다") {
                interceptor.intercept(request("http://ai.internal/x"), byteArrayOf(), execution(HttpStatus.ACCEPTED))

                messages()[1] shouldContain "status=202"
                messages()[1] shouldContain "headerElapsedMs="
            }

            it("host와 path만 남기고 query·userinfo·fragment는 남기지 않는다") {
                interceptor.intercept(
                    request("https://id:s3cr3t@linear.test/oauth/token?client_secret=super-secret&code=abc#frag"),
                    byteArrayOf(),
                    execution(HttpStatus.OK),
                )

                messages().forEach {
                    it shouldNotContain "super-secret"
                    it shouldNotContain "client_secret"
                    it shouldNotContain "s3cr3t"
                    it shouldNotContain "@"
                    it shouldNotContain "?"
                    it shouldNotContain "#"
                }
                messages()[0] shouldContain "linear.test/oauth/token"
            }

            it("host를 파싱할 수 없어도 authority를 남긴다") {
                // underscore 가 든 호스트는 `URI.host` 가 null 입니다.
                interceptor.intercept(request("http://my_host:8000/x"), byteArrayOf(), execution(HttpStatus.OK))

                messages()[0] shouldContain "my_host:8000/x"
            }

            it("포트가 있으면 함께 남긴다") {
                interceptor.intercept(request("http://ai.internal:8000/x"), byteArrayOf(), execution(HttpStatus.OK))

                messages()[0] shouldContain "ai.internal:8000/x"
            }
        }

        describe("의존 서비스가 오류를 내면") {
            it("상태 코드를 받았어도 WARN으로 남긴다") {
                interceptor.intercept(
                    request("http://ai.internal/internal/v1/analyses"),
                    byteArrayOf(),
                    execution(HttpStatus.INTERNAL_SERVER_ERROR),
                )

                appender.list.last().level shouldBe Level.WARN
                messages().last() shouldContain "status=500"
            }

            it("2xx는 INFO로 남긴다") {
                interceptor.intercept(request("http://ai.internal/x"), byteArrayOf(), execution(HttpStatus.OK))

                appender.list.all { it.level == Level.INFO } shouldBe true
            }
        }

        describe("상태 줄을 못 읽으면") {
            it("응답을 닫고 WARN으로 남긴다") {
                // SimpleClientHttpRequestFactory 는 statusCode 접근 시점에 상태 줄을 읽습니다. 여기서 터지면 아무도 응답을 닫지 않습니다.
                var closed = false
                val stalled = mockk<ClientHttpRequestExecution> {
                    every { execute(any(), any()) } returns mockk<ClientHttpResponse> {
                        every { statusCode } throws IOException("read timeout")
                        every { close() } answers { closed = true }
                    }
                }

                shouldThrow<IOException> {
                    interceptor.intercept(request("http://ai.internal/x"), byteArrayOf(), stalled)
                }

                closed shouldBe true
                appender.list.last().level shouldBe Level.WARN
                messages().last() shouldContain "상태 줄 수신 실패"
            }

            it("같은 실패를 두 번 남기지 않는다") {
                val stalled = mockk<ClientHttpRequestExecution> {
                    every { execute(any(), any()) } returns mockk<ClientHttpResponse>(relaxed = true) {
                        every { statusCode } throws IOException("read timeout")
                    }
                }

                shouldThrow<IOException> {
                    interceptor.intercept(request("http://ai.internal/x"), byteArrayOf(), stalled)
                }

                appender.list shouldHaveSize 2
            }
        }

        describe("응답을 못 받으면") {
            it("WARN으로 남기고 예외를 그대로 올린다") {
                val failing = mockk<ClientHttpRequestExecution> {
                    every { execute(any(), any()) } throws IOException("connection reset")
                }

                shouldThrow<IOException> {
                    interceptor.intercept(request("http://ai.internal/x"), byteArrayOf(), failing)
                }

                appender.list.last().level shouldBe Level.WARN
                messages().last() shouldContain "외부 호출 실패"
                messages().last() shouldContain "exception=IOException"
            }

            it("스택트레이스를 붙이지 않는다") {
                val failing = mockk<ClientHttpRequestExecution> {
                    every { execute(any(), any()) } throws IOException("connection reset")
                }

                shouldThrow<IOException> {
                    interceptor.intercept(request("http://ai.internal/x"), byteArrayOf(), failing)
                }

                appender.list.last().throwableProxy shouldBe null
            }
        }
    })
