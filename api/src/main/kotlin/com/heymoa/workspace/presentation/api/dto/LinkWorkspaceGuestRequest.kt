package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotBlank

data class LinkWorkspaceGuestRequest(
    @field:NotBlank
    val targetUserId: String,
)
