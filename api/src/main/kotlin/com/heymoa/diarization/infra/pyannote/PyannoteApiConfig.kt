package com.heymoa.diarization.infra.pyannote

import com.heymoa.shared.infra.DiarizationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration
class PyannoteApiConfig {
    @Bean
    fun pyannoteApi(builder: RestClient.Builder, properties: DiarizationProperties): PyannoteApi {
        val restClient = builder
            .baseUrl(properties.pyannote.baseUrl.toString())
            .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer ${properties.pyannote.apiKey}")
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient(PyannoteApi::class.java)
    }
}
