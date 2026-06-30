package com.realillust.webhook.application

import com.realillust.webhook.domain.WebhookDelivery
import java.time.Instant

interface WebhookDeliveryDao {
    fun findDue(limit: Int, now: Instant): List<WebhookDelivery>
}
