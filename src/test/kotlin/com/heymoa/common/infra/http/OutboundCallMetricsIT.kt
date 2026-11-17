package com.heymoa.common.infra.http

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.TimeUnit

class OutboundCallMetricsIT {
    private lateinit var server: MockWebServer
    private lateinit var registry: SimpleMeterRegistry
    private lateinit var client: RestClient

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        registry = SimpleMeterRegistry()
        client = RestClient.builder()
            .requestFactory(JdkClientHttpRequestFactory().apply { setReadTimeout(READ_TIMEOUT) })
            .requestInterceptor(OutboundHttpLoggingInterceptor(OutboundCallMetrics(registry)))
            .build()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    @Test
    fun `2xx 는 성공으로 센다`() {
        server.enqueue(MockResponse().setResponseCode(202))
        get()
        assertOutcome("success")
    }

    @Test
    fun `4xx 는 클라이언트 오류로 센다`() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertThatThrownBy { get() }.isNotNull()
        assertOutcome("client_error")
    }

    @Test
    fun `429 는 한도로 센다 — 4xx 와 갈라야 대응이 갈린다`() {
        server.enqueue(MockResponse().setResponseCode(429))
        assertThatThrownBy { get() }.isNotNull()
        assertOutcome("throttled")
    }

    @Test
    fun `Retry-After 를 든 4xx 도 한도로 센다 — GitHub 이 403 으로 알린다`() {
        server.enqueue(MockResponse().setResponseCode(403).setHeader("Retry-After", "60"))
        assertThatThrownBy { get() }.isNotNull()
        assertOutcome("throttled")
    }

    @Test
    fun `Retry-After 를 든 503 은 서버 오류가 아니라 한도로 센다`() {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "120"))
        assertThatThrownBy { get() }.isNotNull()
        assertOutcome("throttled")
    }

    @Test
    fun `5xx 는 서버 오류로 센다`() {
        server.enqueue(MockResponse().setResponseCode(503))
        assertThatThrownBy { get() }.isNotNull()
        assertOutcome("server_error")
    }

    @Test
    fun `상태 줄이 안 오면 타임아웃으로 센다`() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("{}")
                .setHeadersDelay(READ_TIMEOUT.toMillis() * 4, TimeUnit.MILLISECONDS),
        )
        assertThatThrownBy { get() }.isNotNull()
        assertOutcome("timeout")
    }

    @Test
    fun `본문에서 멎는 상대는 성공으로 세어진다 — 상태 줄까지만 본다`() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("{}")
                .setBodyDelay(READ_TIMEOUT.toMillis() * 4, TimeUnit.MILLISECONDS),
        )
        get()
        assertOutcome("success")
    }

    @Test
    fun `아무도 안 듣는 포트는 연결 실패로 센다`() {
        val closedPort = ServerSocket(0).use { it.localPort }

        assertThatThrownBy {
            client.get().uri("http://localhost:$closedPort/ping").retrieve().toBodilessEntity()
        }.isNotNull()

        assertOutcome("connect_failure")
    }

    /** 없는 카운터도 `counter(...)` 로 찾으면 그 자리에서 0 으로 만들어져, 등록된 미터를 이름으로 훑어 봅니다. */
    private fun assertOutcome(expected: String) {
        val counters = registry.find(OutboundCallMetrics.CALLS).counters()
        assertThat(counters).hasSize(1)

        val only = counters.single()
        assertThat(only.id.getTag("outcome")).isEqualTo(expected)
        assertThat(only.id.getTag("target")).isEqualTo("localhost")
        assertThat(only.count()).isEqualTo(1.0)
    }

    private fun get() = client.get().uri(server.url("/ping").toString()).retrieve().toBodilessEntity()

    private companion object {
        val READ_TIMEOUT: Duration = Duration.ofMillis(300)
    }
}
