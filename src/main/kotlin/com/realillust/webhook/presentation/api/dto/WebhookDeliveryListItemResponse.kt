package com.realillust.webhook.presentation.api.dto

import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import java.time.Instant

data class WebhookDeliveryListItemResponse(
    val deliveryId: String,
    val endpointId: Long,
    val analysisId: Long,
    val eventType: String,
    val status: String,
    val attempts: Int,
    val nextAttemptAt: Instant,
    val lastStatusCode: Int?,
    val lastErrorMessage: String?,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: WebhookDeliveryListItemResult): WebhookDeliveryListItemResponse =
            WebhookDeliveryListItemResponse(
                deliveryId = result.deliveryId.toString(),
                endpointId = result.endpointId,
                analysisId = result.analysisId,
                eventType = result.eventType,
                status = result.status.name,
                attempts = result.attempts,
                nextAttemptAt = result.nextAttemptAt,
                lastStatusCode = result.lastStatusCode,
                lastErrorMessage = result.lastErrorMessage,
                createdAt = result.createdAt,
            )
    }
}
