package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.shared.infra.AnalysisProperties
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.springboot.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.net.URI

class AgentChatCircuitBreakerIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    @Test
    fun `5xx 가 문턱을 넘으면 회로가 열리고 그 뒤로는 상대에게 요청이 안 간다`() {
        repeat(CALLS) { server.enqueue(MockResponse().setResponseCode(502)) }

        runWithBreaker { client, breaker ->
            repeat(CALLS) { assertThatThrownBy { client.start(CHAT_ID, REQUEST) }.isNotNull() }

            assertThat(breaker.state).isEqualTo(CircuitBreaker.State.OPEN)
            assertThat(server.requestCount).isLessThan(CALLS)
        }
    }

    @Test
    fun `4xx 거절은 회로를 안 연다 — 같은 요청은 또 거절될 뿐 상대가 아픈 것이 아니다`() {
        repeat(CALLS) { server.enqueue(MockResponse().setResponseCode(400)) }

        runWithBreaker { client, breaker ->
            repeat(CALLS) { assertThatThrownBy { client.start(CHAT_ID, REQUEST) }.isNotNull() }

            assertThat(breaker.state).isEqualTo(CircuitBreaker.State.CLOSED)
            assertThat(server.requestCount).isEqualTo(CALLS)
            assertThat(breaker.metrics.numberOfBufferedCalls).isEqualTo(CALLS)
        }
    }

    private fun runWithBreaker(assertions: (AgentChatAiClient, CircuitBreaker) -> Unit) {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    AopAutoConfiguration::class.java,
                    RestClientAutoConfiguration::class.java,
                    CircuitBreakerAutoConfiguration::class.java,
                ),
            )
            .withUserConfiguration(AgentChatCircuitBreakerConfig::class.java)
            .withBean(AnalysisProperties::class.java, { properties() })
            .withBean(AgentChatAiClient::class.java)
            .withPropertyValues(
                "resilience4j.circuitbreaker.instances.${AgentChatAiClient.CIRCUIT_BREAKER}" +
                    ".sliding-window-type=COUNT_BASED",
                "resilience4j.circuitbreaker.instances.${AgentChatAiClient.CIRCUIT_BREAKER}.sliding-window-size=10",
                "resilience4j.circuitbreaker.instances.${AgentChatAiClient.CIRCUIT_BREAKER}" +
                    ".minimum-number-of-calls=5",
                "resilience4j.circuitbreaker.instances.${AgentChatAiClient.CIRCUIT_BREAKER}" +
                    ".failure-rate-threshold=50",
            )
            .run { context ->
                assertions(
                    context.getBean(AgentChatAiClient::class.java),
                    context.getBean(CircuitBreakerRegistry::class.java)
                        .circuitBreaker(AgentChatAiClient.CIRCUIT_BREAKER),
                )
            }
    }

    private fun properties() = AnalysisProperties(
        ai = AnalysisProperties.AiProperties(
            baseUrl = URI.create(server.url("/").toString()),
            callbackBaseUrl = URI.create("https://example.test"),
        ),
    )

    private companion object {
        const val CALLS = 6
        const val CHAT_ID = "0RN0G92Y51MY0"
        val REQUEST = AgentChatMessageApiRequest(
            message = "안녕",
            workspaceId = "0RN0G92Y51MY2",
            noteIds = emptyList(),
            projectIds = emptyList(),
            requestedBy = "테스터",
            requestedByUserId = "0RN0G92Y51MY3",
            turnId = "0RN0G92Y51MY1",
            toolCredentials = emptyMap(),
        )
    }
}
