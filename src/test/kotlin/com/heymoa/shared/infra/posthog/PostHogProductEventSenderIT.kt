package com.heymoa.shared.infra.posthog

import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * 제품 사건이 PostHog 수집 엔드포인트에 **실제 소켓으로** 도착하는지 본다(APP-1071). 실행기는 호출 스레드에서 바로
 * 돌려 도착을 기다리지 않는다.
 */
class PostHogProductEventSenderIT {
    private lateinit var server: MockWebServer
    private val mapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun sender(apiKey: String) = PostHogProductEventSender(
        RestClient.builder(),
        PostHogProperties(apiKey, server.url("/").toString().removeSuffix("/")),
        Executor { it.run() },
    )

    private val event = ProductEvent(
        ProductEventName.MEETING_ANALYSIS_COMPLETED,
        "0R1Q2TKR2P4K0",
        "0R1Q2CDBEP4NP",
        mapOf("summary" to true, "failed_regions" to 0),
    )

    @Test
    fun `키가 있으면 사건 하나를 수집 엔드포인트에 본문으로 보낸다`() {
        server.enqueue(MockResponse().setResponseCode(200))

        sender("phc_test").capture(event)

        val recorded = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/i/v0/e/")
        val body = mapper.readTree(recorded.body.readUtf8())
        assertThat(body.path("api_key").asString()).isEqualTo("phc_test")
        assertThat(body.path("event").asString()).isEqualTo("meeting_analysis_completed")
        assertThat(body.path("distinct_id").asString()).isEqualTo("0R1Q2TKR2P4K0")
        val properties = body.path("properties")
        assertThat(properties.path("workspace_id").asString()).isEqualTo("0R1Q2CDBEP4NP")
        assertThat(properties.path("summary").asBoolean()).isTrue()
        assertThat(properties.path("failed_regions").asInt()).isZero()
        // 서버 IP 로 위치를 추정해 web 이 남긴 사람의 위치를 덮지 않는다
        assertThat(properties.path("\$geoip_disable").asBoolean()).isTrue()
    }

    @Test
    fun `키가 비면 아무 요청도 보내지 않는다`() {
        sender("").capture(event)

        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `PostHog 가 실패해도 예외를 밖으로 던지지 않는다`() {
        server.enqueue(MockResponse().setResponseCode(500))

        assertThatCode { sender("phc_test").capture(event) }.doesNotThrowAnyException()
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }
}
