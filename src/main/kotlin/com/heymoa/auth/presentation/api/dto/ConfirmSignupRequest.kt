package com.heymoa.auth.presentation.api.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ConfirmSignupRequest(
    @field:NotBlank
    @field:Size(max = 100)
    val name: String,
)
