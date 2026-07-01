package com.realillust.webhook.presentation.api.dto

import com.realillust.webhook.application.dto.WebhookEndpointResult

data class WebhookEndpointResponse(val id: String, val url: String, val enabled: Boolean, val hasSecret: Boolean)

fun WebhookEndpointResult.toResponse(): WebhookEndpointResponse = WebhookEndpointResponse(
    id = id,
    url = url,
    enabled = enabled,
    hasSecret = hasSecret,
)
