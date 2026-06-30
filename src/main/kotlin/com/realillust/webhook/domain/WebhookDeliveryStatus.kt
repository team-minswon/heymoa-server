package com.realillust.webhook.domain

enum class WebhookDeliveryStatus {
    PENDING,
    DELIVERING,
    SUCCEEDED,
    ABANDONED,
}
