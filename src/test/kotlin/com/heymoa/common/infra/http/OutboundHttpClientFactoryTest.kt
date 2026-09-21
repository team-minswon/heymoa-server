package com.heymoa.common.infra.http

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.client.JdkClientHttpRequestFactory

/**
 * 나가는 HTTP 구현을 **JDK 로 못박은 것이 실제로 먹는지** 지킵니다.
 *
 * Boot 는 request factory 를 `HttpComponents → Jetty → Reactor → JDK` 순으로 **탐지**합니다.
 * 우리는 오래 JDK 를 써 왔는데, AWS SDK 가 `apache5-client` 를 끌고 오면서 **탐지 1순위가
 * 충족됐습니다** — `application.yml` 의 `spring.http.clients.imperative.factory: jdk` 가 없으면
 * 커넥션 풀링·keep-alive·타임아웃 해석이 전부 다른 구현으로 **조용히 갈아탑니다.**
 *
 * 그래서 이 검사는 선언을 되읽는 것이 아닙니다. 두 번째 케이스가 **고정을 빼면 실제로 갈아탄다**는
 * 것을 보이므로, 첫 번째 케이스가 깨지는 날은 정말로 스택이 바뀐 날입니다 (rule `testing`).
 */
class OutboundHttpClientFactoryTest {
    private val runner = ApplicationContextRunner().withConfiguration(
        AutoConfigurations.of(
            HttpClientAutoConfiguration::class.java,
            ImperativeHttpClientAutoConfiguration::class.java,
        ),
    )

    @Test
    fun `나가는 호출은 JDK HttpClient 로 나간다`() {
        runner.withPropertyValues("spring.http.clients.imperative.factory=jdk")
            .run { context ->
                assertThat(context.getBean(ClientHttpRequestFactory::class.java))
                    .isInstanceOf(JdkClientHttpRequestFactory::class.java)
            }
    }

    @Test
    fun `고정을 빼면 클래스패스에 있는 Apache 로 갈아탄다`() {
        runner.run { context ->
            assertThat(context.getBean(ClientHttpRequestFactory::class.java))
                .`as`("이 단언이 깨졌다면 탐지 결과가 바뀐 것입니다 — 고정이 여전히 필요한지 다시 보세요")
                .isNotInstanceOf(JdkClientHttpRequestFactory::class.java)
        }
    }
}
