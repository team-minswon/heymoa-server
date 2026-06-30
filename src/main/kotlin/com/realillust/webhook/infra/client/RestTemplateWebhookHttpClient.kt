package com.realillust.webhook.infra.client

import com.realillust.webhook.application.WebhookHttpClient
import com.realillust.webhook.application.WebhookHttpClientException
import com.realillust.webhook.application.WebhookHttpResponse
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.client.RestTemplate

@Component
class RestTemplateWebhookHttpClient : WebhookHttpClient {
    private val restTemplate = RestTemplate()

    override fun post(url: String, secret: String?, payload: String): WebhookHttpResponse {
        val headers = HttpHeaders().apply {
            contentType = MediaType.APPLICATION_JSON
            secret?.let { set("X-Realillust-Webhook-Secret", it) }
        }
        return try {
            val response = restTemplate.postForEntity(url, HttpEntity(payload, headers), String::class.java)
            WebhookHttpResponse(response.statusCode.value())
        } catch (e: RestClientResponseException) {
            throw WebhookHttpClientException("Webhook response error.", e.statusCode.value(), e)
        } catch (e: RuntimeException) {
            throw WebhookHttpClientException("Webhook request failed.", null, e)
        }
    }
}
