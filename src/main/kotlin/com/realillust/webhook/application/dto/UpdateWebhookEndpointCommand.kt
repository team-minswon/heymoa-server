package com.realillust.webhook.application.dto

import java.util.UUID

data class UpdateWebhookEndpointCommand(
    val userId: Long,
    val organizationPublicId: String,
    val endpointPublicId: UUID,
    val url: String,
    val enabled: Boolean,
    val secret: String?,
)
