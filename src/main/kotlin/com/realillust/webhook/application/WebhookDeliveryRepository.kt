package com.realillust.webhook.application

import com.realillust.webhook.domain.WebhookDelivery

interface WebhookDeliveryRepository {
    fun save(delivery: WebhookDelivery): WebhookDelivery
    fun saveAll(deliveries: List<WebhookDelivery>): List<WebhookDelivery>
}
