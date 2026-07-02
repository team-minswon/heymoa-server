package com.realillust.webhook.application.dto

import com.realillust.webhook.domain.WebhookDeliveryStatus

data class WebhookDeliveryFilter(
    val status: WebhookDeliveryStatus? = null,
    val eventType: String? = null,
    val endpointId: Long? = null,
)
