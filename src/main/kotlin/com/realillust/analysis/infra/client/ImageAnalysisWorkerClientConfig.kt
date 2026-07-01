package com.realillust.analysis.infra.client

import com.realillust.analysis.application.ImageAnalysisWorkerProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.client.ClientHttpResponse
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory
import org.springframework.web.service.invoker.createClient

@Configuration
class ImageAnalysisWorkerClientConfig(private val properties: ImageAnalysisWorkerProperties) {

    @Bean
    fun imageAnalysisWorkerHttpClient(): ImageAnalysisWorkerHttpClient {
        val requestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(properties.connectTimeout)
            setReadTimeout(properties.readTimeout)
        }

        val restClient = RestClient.builder()
            .requestFactory(requestFactory)
            .baseUrl(properties.baseUrl)
            .defaultStatusHandler(HttpStatusCode::isError, ::handleErrorResponse)
            .build()

        return HttpServiceProxyFactory
            .builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient<ImageAnalysisWorkerHttpClient>()
    }

    private fun handleErrorResponse(request: HttpRequest, response: ClientHttpResponse) {
        val url = request.uri.toString()
        val statusCode = response.statusCode

        when {
            statusCode == HttpStatus.TOO_MANY_REQUESTS ->
                throw RetryableImageAnalysisWorkerClientException("이미지 분석 worker 요청 한도 초과: $url")

            statusCode.is4xxClientError ->
                throw NonRetryableImageAnalysisWorkerClientException(
                    "이미지 분석 worker 클라이언트 오류: $statusCode - $url",
                )

            statusCode.is5xxServerError ->
                throw RetryableImageAnalysisWorkerClientException(
                    "이미지 분석 worker 서버 오류: $statusCode - $url",
                )
        }
    }
}
