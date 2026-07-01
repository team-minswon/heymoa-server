package com.realillust.webhook.presentation.scheduler

import com.realillust.webhook.application.WebhookDeliveryHandler
import com.realillust.webhook.application.WebhookDeliveryProperties
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class WebhookDeliveryScheduler(
    private val webhookDeliveryHandler: WebhookDeliveryHandler,
    private val properties: WebhookDeliveryProperties,
) {
    @Scheduled(fixedDelayString = "\${webhook.delivery.fixed-delay}")
    fun run() {
        webhookDeliveryHandler.deliverDue(properties.batchSize)
    }
}
