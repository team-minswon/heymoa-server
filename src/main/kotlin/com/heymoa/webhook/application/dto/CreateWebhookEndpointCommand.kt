package com.heymoa.webhook.application.dto

data class CreateWebhookEndpointCommand(
    val userId: Long,
    val organizationPublicId: String,
    val url: String,
    val enabled: Boolean,
    val secret: String?,
)
