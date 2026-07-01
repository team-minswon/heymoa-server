package com.realillust.organization.presentation.api.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class UpdateOrganizationRequest(
    @field:NotBlank
    @field:Size(max = 255)
    val name: String,
)
