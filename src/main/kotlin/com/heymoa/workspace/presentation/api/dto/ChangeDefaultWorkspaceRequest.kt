package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ChangeDefaultWorkspaceRequest(
    @field:NotBlank
    @field:Size(min = 13, max = 13)
    val workspaceId: String,
)
