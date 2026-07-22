package com.heymoa.analysis.infra.ai

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration
class HeymoaAiApiConfig {
    @Bean
    fun heymoaAiApi(builder: RestClient.Builder, properties: AnalysisProperties): HeymoaAiApi {
        val restClient = builder.baseUrl(properties.ai.baseUrl.toString()).build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient(HeymoaAiApi::class.java)
    }
}
