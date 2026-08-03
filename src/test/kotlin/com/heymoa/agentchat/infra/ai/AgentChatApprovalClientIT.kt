package com.heymoa.agentchat.infra.ai

import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiClientConfig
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
 * 도구 승인 재개도 분석 접수와 같은 평문 heymoa-ai 대상이라 같은 결함을 갖는다 (APP-217).
 * 분석보다 호출 빈도가 낮아 아직 안 터졌을 뿐이라, 실제 소켓으로 본문 도착을 못박는다.
 */
class AgentChatApprovalClientIT {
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

    private fun client(): AgentChatApprovalClient {
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://${server.hostName}:${server.port}"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        return AgentChatApprovalClient(
            RestClient.builder(),
            properties,
            HeymoaAiClientConfig().heymoaAiRequestFactory(ClientHttpRequestFactorySettings.defaults()),
        )
    }

    @Test
    fun `승인 결정을 본문에 실어 보내고 h2c 업그레이드를 시도하지 않는다`() {
        server.enqueue(MockResponse().setResponseCode(204))

        assertThat(client().resolve("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", "APPROVE")).isTrue()

        val recorded = server.takeRequest()
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/0HZX2K7M9Q4AB/approvals/0K9GVJT2C4Q1Z")
        assertThat(recorded.body.size).isGreaterThan(0)
        assertThat(recorded.body.readUtf8()).contains("APPROVE")
        assertThat(recorded.getHeader("Upgrade")).isNull()
    }

    @Test
    fun `AI가 승인을 모르면 404를 false로 바꾼다`() {
        server.enqueue(MockResponse().setResponseCode(404))

        assertThat(client().resolve("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", "REJECT")).isFalse()

        // 404를 false로 바꾸는 경로에서도 결정이 실려 나갔는지 본다 — 본문이 비면 AI는 404가 아니라
        // 400을 줬을 것이고, 그러면 이 테스트가 검증하는 매핑 자체가 허구다.
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/0HZX2K7M9Q4AB/approvals/0K9GVJT2C4Q1Z")
        assertThat(recorded.body.readUtf8()).isEqualTo("""{"decision":"REJECT"}""")
    }
}
