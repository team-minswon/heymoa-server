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

/**
 * 결과 분류를 **진짜 소켓으로** 확인한다.
 *
 * 손으로 만든 예외를 넣어 단언하면 「내가 생각한 예외 타입」을 되읽을 뿐이라, 실제로 다른
 * 타입이 올라오면 통과한 채로 분류가 틀린다 (rule `testing` 의 거울 테스트). 여기서 읽기
 * 타임아웃과 연결 실패는 실제로 나게 만든다.
 *
 * DB 가 필요 없어 `AbstractIntegrationTest` 를 상속하지 않는다.
 */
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

    /**
     * **5xx 판정보다 헤더를 먼저 본다.** `503 + Retry-After` 는 상대가 고장 난 것이 아니라
     * 「지금 말고 그때 와라」다. 순서를 뒤집으면 그 조합이 전부 `server_error` 로 새어,
     * 한도에 걸린 것과 상대가 망가진 것이 한 칸에 섞인다.
     */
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

    /**
     * **이 카운터가 못 보는 자리를 못박는다.** 인터셉터는 상태 줄까지만 보므로, 헤더를 200 으로
     * 보내 놓고 본문에서 멎는 상대는 여기서 **성공으로 세어진다.** 호출부는 그 뒤에 타임아웃을
     * 받지만 그 실패는 인터셉터를 지나지 않는다.
     *
     * 본문까지 감싸면 막을 수 있지만 그러면 **SSE passthrough 가 전부 타임아웃으로 잡힌다** —
     * 그 스트림은 오래 열려 있는 것이 정상이다. 그래서 고치지 않고 한계로 둔다.
     *
     * 이 테스트가 빨개졌다면 누군가 본문까지 감싼 것이다. 그때 SSE 를 같이 봐야 한다.
     */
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

    /**
     * **존재하지 않는 카운터도 `counter(...)` 로 찾으면 그 자리에서 만들어져 0 으로 읽힌다.**
     * 그러면 분류가 통째로 빠져도 「0 이 아님」 단언이 아니고서는 안 걸린다. 그래서 등록된
     * 미터를 이름으로 훑어 **태그가 실제로 그것 하나인지**를 본다.
     */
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
