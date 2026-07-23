package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank

data class CreateWorkspaceInvitationRequest(
    @field:NotBlank
    @field:Email
    val email: String,
    val role: WorkspaceMemberRole,
)
