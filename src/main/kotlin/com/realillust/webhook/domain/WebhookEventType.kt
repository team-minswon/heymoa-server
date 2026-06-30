package com.realillust.webhook.domain

enum class WebhookEventType(val value: String) {
    ANALYSIS_SUCCEEDED("analysis.succeeded"),
    ANALYSIS_FAILED("analysis.failed"),
    ANALYSIS_EXPIRED("analysis.expired"),
}
