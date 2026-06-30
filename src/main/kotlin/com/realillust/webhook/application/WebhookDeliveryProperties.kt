package com.realillust.webhook.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "webhook.delivery")
data class WebhookDeliveryProperties(
    val fixedDelay: Duration,
    val connectTimeout: Duration,
    val readTimeout: Duration,
    val maxAttempts: Int,
    val maxBackoff: Duration,
    val batchSize: Int,
)
