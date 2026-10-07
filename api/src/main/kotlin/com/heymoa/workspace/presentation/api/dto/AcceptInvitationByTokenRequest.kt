package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class AcceptInvitationByTokenRequest(
    @field:NotBlank
    @field:Size(max = 64)
    val token: String,
)
