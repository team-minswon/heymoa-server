package com.heymoa.webhook.presentation.api.dto

import com.heymoa.webhook.application.dto.WebhookAttemptListItemResult
import java.time.Instant

data class WebhookAttemptListItemResponse(
    val attemptNumber: Int,
    val responseStatus: Int?,
    val errorType: String?,
    val responseBodyExcerpt: String?,
    val latencyMs: Int,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: WebhookAttemptListItemResult): WebhookAttemptListItemResponse = WebhookAttemptListItemResponse(
            attemptNumber = result.attemptNumber,
            responseStatus = result.responseStatus,
            errorType = result.errorType,
            responseBodyExcerpt = result.responseBodyExcerpt,
            latencyMs = result.latencyMs,
            createdAt = result.createdAt,
        )
    }
}
