package com.heymoa.analysis.infra.ai

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings
import org.springframework.web.client.RestClient
import java.net.URI

/**
 * heymoa-ai 호출을 **실제 소켓**으로 검증한다.
 *
 * 소켓을 타는 것이 이 테스트의 핵심이다. `MockRestServiceServer`는 요청을 가로채 검증만 하므로
 * HTTP 프로토콜 협상이 일어나지 않고, 따라서 APP-217(h2c 업그레이드로 요청 본문 유실)을 못 잡는다.
 * 그 결함이 프로덕션에서 분석을 10시간 동안 100% 실패시키는 내내 기존 단위 테스트는 통과했다.
 */
class HeymoaAiApiIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun api(): HeymoaAiApi {
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://${server.hostName}:${server.port}"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        val factory = HeymoaAiClientConfig().heymoaAiRequestFactory(ClientHttpRequestFactorySettings.defaults())
        return HeymoaAiApiConfig().heymoaAiApi(RestClient.builder(), properties, factory)
    }

    @Test
    fun `본문을 비우는 h2c 업그레이드를 시도하지 않는다`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"requestId":"0K9GVJT2C4Q1Z"}"""),
        )

        api().createMeetingAnalysis("""{"requestId":"0K9GVJT2C4Q1Z"}""")

        val recorded = server.takeRequest()
        assertThat(recorded.path).isEqualTo("/internal/v1/meeting-analyses")
        // 이 셋이 APP-217의 회귀 감시다. HTTP/2 기본값으로 되돌리면 JDK 클라이언트가 본문 없는
        // 업그레이드 요청을 보내고, 상대가 101이 아닌 정상 응답을 주므로 재시도하지 않는다 —
        // 프로덕션에서 벌어진 일 그대로다.
        assertThat(recorded.body.readUtf8()).isEqualTo("""{"requestId":"0K9GVJT2C4Q1Z"}""")
        assertThat(recorded.getHeader("Upgrade")).isNull()
        assertThat(recorded.getHeader("HTTP2-Settings")).isNull()
    }
}
