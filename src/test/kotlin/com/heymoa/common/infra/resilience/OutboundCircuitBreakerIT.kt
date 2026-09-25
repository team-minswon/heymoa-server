package com.heymoa.common.infra.resilience

import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.diarization.infra.pyannote.dto.DiarizeApiRequest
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

/**
 * 차단기가 **선언형 HTTP Interface 에 실제로 걸리는지** 확인한다.
 *
 * `@CircuitBreaker` 는 AOP 애스펙트로 동작한다. 애스펙트 빈은 r4j 자동설정이 내지만 그것을
 * 부르는 auto-proxy creator 는 `AopAutoConfiguration` 몫이라, **둘 중 하나가 빠져도 컴파일과
 * ktlint 는 통과하고 회로만 영원히 닫혀 있는다.** 그 침묵을 여기서 깬다. weaver 자체는
 * `spring-aspects` 가 전이로도 끌고 오므로 `starter-aspectj` 유무는 이 검사가 감지하지 못한다.
 *
 * DB 가 필요 없어 `AbstractIntegrationTest` 를 상속하지 않는다.
 */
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
            // 회로 상태만 보면 「열렸다」를 선언에서 되읽는 것에 가깝다. **상대에게 정말 안 갔는지**가
            // 차단기에 대한 옳은 단언이다.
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
            // **「회로가 안 열렸다」만으로는 부족하다.** 차단기가 아예 안 돌아도 CLOSED 다.
            // 창에 호출이 실제로 담겼는지를 봐야 둘이 갈린다.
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
            // **`AopAutoConfiguration` 이 없으면 이 검사가 통째로 거짓말을 한다.**
            // r4j 의 자동설정은 애스펙트 *빈만* 낸다 -- auto-proxy creator 는 이쪽이 등록한다.
            // 빼면 애스펙트가 존재하지만 아무도 안 불러서, 「4xx 는 회로를 안 연다」가
            // **차단기가 아예 안 돌아서** 초록이 된다.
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

    /** 프로덕션의 `PyannoteApiConfig` 와 같은 조립이다 — 프록시에 애스펙트가 붙는지가 검증 대상이다. */
    @Configuration(proxyBeanMethods = false)
    class TestClientConfig {
        @Bean
        fun pyannoteApi(@Value("\${pyannote.base-url}") baseUrl: String): PyannoteApi = HttpServiceProxyFactory
            .builderFor(RestClientAdapter.create(restClient(baseUrl)))
            .build()
            .createClient(PyannoteApi::class.java)

        /**
         * **factory 를 JDK 로 박는다 — 운영과 같게 맞추는 것이다.**
         *
         * 안 박으면 클래스패스에 있는 Apache HttpClient 5 가 잡히고, 그것은 기본 재시도 전략이
         * 있어 **5xx 를 1초 뒤에 한 번 더 보낸다.** 그러면 논리 호출 하나가 물리 요청 둘이 되어
         * 차단기가 세는 수와 상대가 받는 수가 어긋난다 (`OutboundHttpClientFactoryTest` 가
         * 지키는 그 고정이다).
         */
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
