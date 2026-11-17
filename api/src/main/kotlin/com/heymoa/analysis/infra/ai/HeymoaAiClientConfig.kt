package com.heymoa.analysis.infra.ai

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.ClientHttpRequestFactory
import java.net.http.HttpClient

/**
 * HTTP/1.1 로 고정합니다. JDK [HttpClient] 기본값인 HTTP/2 는 평문 대상에 h2c 업그레이드를 시도하며 첫 요청을 본문 없이 보내고,
 * uvicorn(h11)인 heymoa-ai 는 그 요청을 그대로 받아 `body: Field required` 400 을 냅니다.
 *
 * `requestFactory()` 로 factory 를 바꾸면 auto-config 의 `spring.http.clients` 타임아웃이 같이 사라지므로 [HttpClientSettings] 를 넘깁니다.
 */
@Configuration
class HeymoaAiClientConfig {
    @Bean
    fun heymoaAiRequestFactory(settings: HttpClientSettings): ClientHttpRequestFactory =
        ClientHttpRequestFactoryBuilder.jdk()
            .withHttpClientCustomizer { it.version(HttpClient.Version.HTTP_1_1) }
            .build(settings)
}
