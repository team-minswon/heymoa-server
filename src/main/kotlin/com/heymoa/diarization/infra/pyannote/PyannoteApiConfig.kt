package com.heymoa.diarization.infra.pyannote

import com.heymoa.diarization.infra.DiarizationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration
class PyannoteApiConfig {
    /**
     * `HeymoaAiClientConfig` 의 HTTP/1.1 고정을 물려받지 않는다 — 그 문제는 **평문 상대**에
     * 한정이고 pyannote 는 HTTPS 라 ALPN 으로 정상 협상한다.
     */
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
