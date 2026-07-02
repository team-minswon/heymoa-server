package com.realillust.webhook.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WebhookAttemptListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val attemptNumber: Int,
    val responseStatus: Int?,
    val errorType: String?,
    val responseBodyExcerpt: String?,
    val latencyMs: Int,
    val createdAt: Instant,
)
