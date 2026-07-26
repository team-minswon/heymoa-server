package com.heymoa.analysis.infra.ai

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration
class HeymoaAiApiConfig {
    /**
     * factory는 [HeymoaAiRequestFactory]가 준다 — HTTP/1.1로 고정해야 하는 이유가 거기 적혀 있다.
     * auto-config된 기본 factory를 쓰면 요청 본문이 유실된다 (APP-217).
     */
    @Bean
    fun heymoaAiApi(
        builder: RestClient.Builder,
        properties: AnalysisProperties,
        heymoaAiRequestFactory: ClientHttpRequestFactory,
    ): HeymoaAiApi {
        val restClient = builder
            .baseUrl(properties.ai.baseUrl.toString())
            .requestFactory(heymoaAiRequestFactory)
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient(HeymoaAiApi::class.java)
    }
}
