package com.realillust.webhook.application

class WebhookHttpClientException(message: String, val statusCode: Int? = null, cause: Throwable? = null) :
    RuntimeException(message, cause)
