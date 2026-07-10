package com.heymoa.webhook.application

import com.heymoa.webhook.domain.WebhookDelivery

interface WebhookDeliveryRepository {
    fun save(delivery: WebhookDelivery): WebhookDelivery
    fun saveAll(deliveries: List<WebhookDelivery>): List<WebhookDelivery>
}
