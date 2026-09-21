package com.heymoa.common.infra.http

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient

/**
 * 인터셉터가 **auto-config된 `RestClient.Builder`에 실제로 걸리는지** 확인한다.
 *
 * 단위 테스트는 인터셉터를 직접 불러서 검증하므로 배선이 빠져도 통과한다. 배선이 빠지면
 * 프로덕션 로그가 0줄인데 아무 테스트도 안 깨진다 — 그게 이 IT가 막는 것이다.
 *
 * DB가 필요 없어 `AbstractIntegrationTest`를 상속하지 않는다 (rule `testing`).
 */
class OutboundHttpLoggingWiringIT {
    private lateinit var server: MockWebServer
    private lateinit var appender: ListAppender<ILoggingEvent>
    private val logger = LoggerFactory.getLogger(OutboundHttpLoggingInterceptor::class.java) as Logger

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
    }

    @AfterEach
    fun tearDown() {
        logger.detachAppender(appender)
        server.shutdown()
    }

    @Test
    fun `auto-config된 RestClient Builder로 호출하면 경계 로그가 남는다`() {
        assertBoundaryLogged { it }
    }

    @Test
    fun `requestFactory를 갈아끼워도 경계 로그가 남는다`() {
        // 실제 클라이언트 셋 중 둘(HeymoaAiApi·AgentChatAiClient)이
        // factory를 교체한다. 교체가 인터셉터를 날린다면 이 IT만 빨간불이고 프로덕션은 2/3가 0줄이다.
        assertBoundaryLogged { it.requestFactory(SimpleClientHttpRequestFactory()) }
    }

    private fun assertBoundaryLogged(configure: (RestClient.Builder) -> RestClient.Builder) {
        server.enqueue(MockResponse().setResponseCode(202).setBody("{}"))

        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration::class.java))
            .withBean(SimpleMeterRegistry::class.java)
            .withBean(OutboundCallMetrics::class.java)
            .withBean(OutboundHttpLoggingInterceptor::class.java)
            .withUserConfiguration(OutboundHttpLoggingConfig::class.java)
            .run { context ->
                val builder = configure(context.getBean(RestClient.Builder::class.java))

                builder.build()
                    .post()
                    .uri(server.url("/internal/v1/analyses").toString())
                    .retrieve()
                    .toBodilessEntity()

                // 검증 대상은 로그 2줄이지만, 인터셉터가 요청 자체를 변형하지 않는 것도 한 줄로 못박는다.
                assertThat(server.takeRequest().let { "${it.method} ${it.path}" })
                    .isEqualTo("POST /internal/v1/analyses")

                val messages = appender.list.map { it.formattedMessage }
                assertThat(messages).hasSize(2)
                assertThat(messages[0]).contains("외부 호출 시작").contains("/internal/v1/analyses")
                assertThat(messages[1]).contains("외부 호출 응답 수신").contains("status=202")
            }
    }
}
