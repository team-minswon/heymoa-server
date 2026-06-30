package com.realillust.webhook.application

import com.realillust.webhook.domain.WebhookDelivery
import java.time.Instant

interface WebhookDeliveryRepository {
    fun save(delivery: WebhookDelivery): WebhookDelivery
    fun saveAll(deliveries: List<WebhookDelivery>): List<WebhookDelivery>
}
