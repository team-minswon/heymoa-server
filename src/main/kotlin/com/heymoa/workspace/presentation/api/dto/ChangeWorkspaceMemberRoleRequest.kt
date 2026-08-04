package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.validation.constraints.NotNull

data class ChangeWorkspaceMemberRoleRequest(
    @field:NotNull(message = "역할은 필수입니다.")
    val role: WorkspaceMemberRole,
)
