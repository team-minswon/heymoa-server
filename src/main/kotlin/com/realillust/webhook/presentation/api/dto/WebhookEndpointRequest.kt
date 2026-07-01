package com.realillust.webhook.presentation.api.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class WebhookEndpointRequest(
    @field:NotBlank
    @field:Size(max = 2048)
    val url: String,
    val enabled: Boolean = true,
    @field:Size(max = 255)
    val secret: String? = null,
)
