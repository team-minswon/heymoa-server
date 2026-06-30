package com.realillust.webhook.application

interface WebhookHttpClient {
    fun post(url: String, secret: String?, payload: String): WebhookHttpResponse
}

data class WebhookHttpResponse(val statusCode: Int)
