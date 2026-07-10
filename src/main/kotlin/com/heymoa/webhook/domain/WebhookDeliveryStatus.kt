package com.heymoa.webhook.domain

enum class WebhookDeliveryStatus {
    PENDING,
    DELIVERING,
    SUCCEEDED,
    ABANDONED,
}
