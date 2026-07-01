package com.realillust.apikey.presentation.api.dto

import jakarta.validation.constraints.Size

data class CreateApiKeyRequest(
    @field:Size(max = 255)
    val name: String? = null,
)
