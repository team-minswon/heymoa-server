package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole

data class CreateWorkspaceInvitationCommand(
    val workspaceId: String,
    val inviterUserId: String,
    val email: String,
    val role: WorkspaceMemberRole,
)
