package com.heymoa.webhook.domain

import org.springframework.stereotype.Component
import java.util.*

@Component
class WebhookEndpointPublicIdGenerator {
    fun generate(): UUID = UUID.randomUUID()
}
