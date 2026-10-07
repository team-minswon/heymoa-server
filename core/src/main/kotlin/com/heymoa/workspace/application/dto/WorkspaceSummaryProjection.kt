package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole

data class WorkspaceSummaryProjection(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: WorkspaceMemberRole,
    val agentAccessAllowed: Boolean,
)
