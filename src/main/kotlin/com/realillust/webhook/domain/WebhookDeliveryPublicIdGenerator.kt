package com.realillust.webhook.domain

import org.springframework.stereotype.Component
import java.util.*

@Component
class WebhookDeliveryPublicIdGenerator {
    fun generate(): UUID = UUID.randomUUID()
}
