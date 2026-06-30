package com.realillust.webhook.presentation.scheduler

import com.realillust.webhook.application.WebhookDeliveryProperties
import com.realillust.webhook.application.WebhookDeliveryService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class WebhookDeliveryScheduler(
    private val webhookDeliveryService: WebhookDeliveryService,
    private val properties: WebhookDeliveryProperties,
) {
    @Scheduled(fixedDelayString = "\${webhook.delivery.fixed-delay}")
    fun run() {
        webhookDeliveryService.deliverDue(properties.batchSize)
    }
}
