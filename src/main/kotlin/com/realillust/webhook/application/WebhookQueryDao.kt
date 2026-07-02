package com.realillust.webhook.application

import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import java.util.UUID

interface WebhookQueryDao {
    fun findDeliveryListItems(
        organizationId: Long,
        filter: WebhookDeliveryFilter,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<WebhookDeliveryListItemResult>

    fun findAttemptListItems(
        organizationId: Long,
        deliveryPublicId: UUID,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<WebhookAttemptListItemResult>
}
