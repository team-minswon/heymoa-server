package com.heymoa.workspace.application.event

import com.heymoa.workspace.domain.WorkspaceMemberRole

data class WorkspaceMemberRoleChangedEvent(
    val workspaceId: String,
    val userId: String,
    val previousRole: WorkspaceMemberRole,
    val role: WorkspaceMemberRole,
)
