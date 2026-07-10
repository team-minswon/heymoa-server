package com.heymoa.webhook.application.dto

import com.heymoa.webhook.domain.WebhookDeliveryStatus

data class WebhookDeliveryFilter(
    val status: WebhookDeliveryStatus? = null,
    val eventType: String? = null,
    val endpointId: Long? = null,
)
