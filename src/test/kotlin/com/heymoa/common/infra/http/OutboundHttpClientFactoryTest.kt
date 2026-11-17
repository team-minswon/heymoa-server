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
 * Boot 는 request factory 를 `HttpComponents → Jetty → Reactor → JDK` 순으로 탐지하고 AWS SDK 가 `apache5-client` 를 끌고 옵니다.
 * `factory: jdk` 고정이 실제로 먹는지 지킵니다.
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
