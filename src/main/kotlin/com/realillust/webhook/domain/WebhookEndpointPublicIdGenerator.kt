package com.realillust.webhook.domain

import org.springframework.stereotype.Component
import java.util.UUID

@Component
class WebhookEndpointPublicIdGenerator {
    fun generate(): UUID = UUID.randomUUID()
}
