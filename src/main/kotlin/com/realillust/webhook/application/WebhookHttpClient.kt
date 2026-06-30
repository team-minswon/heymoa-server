package com.realillust.webhook.application

interface WebhookHttpClient {
    fun post(url: String, headers: Map<String, String>, payload: String): WebhookHttpResponse
}

data class WebhookHttpResponse(val statusCode: Int, val body: String? = null) {
    val isSuccess: Boolean
        get() = statusCode in 200..299
}
