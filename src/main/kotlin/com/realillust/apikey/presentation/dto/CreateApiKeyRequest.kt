package com.realillust.apikey.presentation.dto

import jakarta.validation.constraints.Size

data class CreateApiKeyRequest(
    @field:Size(max = 255)
    val name: String? = null,
)
