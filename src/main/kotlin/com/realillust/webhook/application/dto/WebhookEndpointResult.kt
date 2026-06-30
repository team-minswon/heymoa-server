package com.realillust.webhook.application.dto

data class WebhookEndpointResult(val id: String, val url: String, val enabled: Boolean, val hasSecret: Boolean)
