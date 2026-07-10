package com.heymoa.webhook.application

import com.heymoa.webhook.application.dto.WebhookAttemptListItemResult
import com.heymoa.webhook.application.dto.WebhookDeliveryFilter
import com.heymoa.webhook.application.dto.WebhookDeliveryListItemResult
import java.util.*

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
