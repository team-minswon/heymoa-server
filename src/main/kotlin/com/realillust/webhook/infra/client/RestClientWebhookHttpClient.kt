package com.realillust.webhook.infra.client

import com.realillust.webhook.application.WebhookHttpClient
import com.realillust.webhook.application.WebhookHttpClientException
import com.realillust.webhook.application.WebhookHttpResponse
import com.realillust.webhook.application.WebhookDeliveryProperties
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException

@Component
class RestClientWebhookHttpClient(
    properties: WebhookDeliveryProperties,
    restClientBuilder: RestClient.Builder
) : WebhookHttpClient {
    private val restClient = restClientBuilder
        .requestFactory(SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(properties.connectTimeout.toMillis().toInt())
            setReadTimeout(properties.readTimeout.toMillis().toInt())
        })
        .build()

    override fun post(url: String, headers: Map<String, String>, payload: String): WebhookHttpResponse {
        return try {
            val response = restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_JSON)
                .apply {
                    headers.forEach { (k, v) -> header(k, v) }
                }
                .body(payload)
                .retrieve()
                .toEntity(String::class.java)
            WebhookHttpResponse(response.statusCode.value(), response.body)
        } catch (e: RestClientResponseException) {
            throw WebhookHttpClientException("Webhook response error.", e.statusCode.value(), e)
        } catch (e: RuntimeException) {
            throw WebhookHttpClientException("Webhook request failed.", null, e)
        }
    }
}
