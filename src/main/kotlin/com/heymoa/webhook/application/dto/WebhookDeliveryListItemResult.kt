package com.heymoa.webhook.application.dto

import com.heymoa.webhook.domain.WebhookDeliveryStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant
import java.util.*

data class WebhookDeliveryListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val deliveryId: UUID,
    val endpointId: Long,
    val analysisId: Long,
    val eventType: String,
    val status: WebhookDeliveryStatus,
    val attempts: Int,
    val nextAttemptAt: Instant,
    val lastStatusCode: Int?,
    val lastErrorMessage: String?,
    val createdAt: Instant,
)
