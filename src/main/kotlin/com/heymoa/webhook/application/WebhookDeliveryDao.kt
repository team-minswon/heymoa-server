package com.heymoa.webhook.application

import com.heymoa.webhook.domain.WebhookDelivery
import java.time.Instant

interface WebhookDeliveryDao {
    fun findDue(limit: Int, now: Instant): List<WebhookDelivery>
}
