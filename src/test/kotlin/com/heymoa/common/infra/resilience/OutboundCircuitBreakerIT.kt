package com.heymoa.common.infra.resilience

import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.shared.infra.DiarizationProperties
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
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

class OutboundCircuitBreakerIT {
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
        repeat(CALLS) { server.enqueue(MockResponse().setResponseCode(503)) }

        runWithBreaker { api, breaker ->
            repeat(CALLS) { assertThatThrownBy { api.diarize(REQUEST) }.isNotNull() }

            assertThat(breaker.state).isEqualTo(CircuitBreaker.State.OPEN)
            assertThat(server.requestCount).isLessThan(CALLS)
        }
    }

    @Test
    fun `4xx 는 회로를 안 연다 — 상대가 아픈 것이 아니라 우리가 틀린 것이다`() {
        repeat(CALLS) { server.enqueue(MockResponse().setResponseCode(400)) }

        runWithBreaker { api, breaker ->
            repeat(CALLS) { assertThatThrownBy { api.diarize(REQUEST) }.isNotNull() }

            assertThat(breaker.state).isEqualTo(CircuitBreaker.State.CLOSED)
            assertThat(server.requestCount).isEqualTo(CALLS)
            assertThat(breaker.metrics.numberOfBufferedCalls).isEqualTo(CALLS)
        }
    }

    @Test
    fun `429 는 4xx 여도 회로를 연다 — 상대가 그만하라고 한 것이다`() {
        repeat(CALLS) { server.enqueue(MockResponse().setResponseCode(429)) }

        runWithBreaker { api, breaker ->
            repeat(CALLS) { assertThatThrownBy { api.diarize(REQUEST) }.isNotNull() }

            assertThat(breaker.state).isEqualTo(CircuitBreaker.State.OPEN)
        }
    }

    private fun runWithBreaker(assertions: (PyannoteApi, CircuitBreaker) -> Unit) {
        ApplicationContextRunner()
            // r4j 자동설정은 애스펙트 빈만 내고 auto-proxy creator 는 `AopAutoConfiguration` 이 등록합니다. 빼면 차단기가 아예 안 돌아 초록이 됩니다
            .withConfiguration(
                AutoConfigurations.of(
                    AopAutoConfiguration::class.java,
                    CircuitBreakerAutoConfiguration::class.java,
                ),
            )
            .withUserConfiguration(TestClientConfig::class.java)
            .withPropertyValues(
                "pyannote.base-url=${server.url("/")}",
                "resilience4j.circuitbreaker.instances.pyannote.sliding-window-type=COUNT_BASED",
                "resilience4j.circuitbreaker.instances.pyannote.sliding-window-size=10",
                "resilience4j.circuitbreaker.instances.pyannote.minimum-number-of-calls=5",
                "resilience4j.circuitbreaker.instances.pyannote.failure-rate-threshold=50",
                "resilience4j.circuitbreaker.instances.pyannote.record-exceptions[0]=" +
                    "org.springframework.web.client.HttpServerErrorException",
                "resilience4j.circuitbreaker.instances.pyannote.record-exceptions[1]=" +
                    "org.springframework.web.client.HttpClientErrorException\$TooManyRequests",
                "resilience4j.circuitbreaker.instances.pyannote.record-exceptions[2]=" +
                    "org.springframework.web.client.ResourceAccessException",
            )
            .run { context ->
                assertions(
                    context.getBean(PyannoteApi::class.java),
                    context.getBean(CircuitBreakerRegistry::class.java).circuitBreaker("pyannote"),
                )
            }
    }

    @Configuration(proxyBeanMethods = false)
    class TestClientConfig {
        @Bean
        fun pyannoteApi(@Value("\${pyannote.base-url}") baseUrl: String): PyannoteApi = HttpServiceProxyFactory
            .builderFor(RestClientAdapter.create(restClient(baseUrl)))
            .build()
            .createClient(PyannoteApi::class.java)

        /** Apache HttpClient 5 는 5xx 를 1초 뒤 한 번 더 보내 차단기 수가 어긋나므로 운영처럼 factory 를 JDK 로 박습니다. */
        private fun restClient(baseUrl: String): RestClient = RestClient.builder()
            .baseUrl(baseUrl)
            .requestFactory(JdkClientHttpRequestFactory())
            .build()
    }

    private companion object {
        const val CALLS = 6
        val REQUEST = DiarizeApiRequest(
            url = "https://example.test/a.wav",
            webhook = "https://example.test/hook",
            options = DiarizationProperties.DiarizeOptions(model = "precision-2"),
        )
    }
}
