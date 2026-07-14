package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotBlank

data class CreateWorkspaceRequest(
    @field:NotBlank
    val name: String,
    val description: String? = null,
)
