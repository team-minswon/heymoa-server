package com.realillust.webhook.application.dto

import com.querydsl.core.annotations.QueryProjection
import com.realillust.webhook.domain.WebhookDeliveryStatus
import java.time.Instant
import java.util.UUID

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
