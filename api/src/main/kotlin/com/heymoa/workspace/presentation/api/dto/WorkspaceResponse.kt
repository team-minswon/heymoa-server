package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection

data class WorkspaceResponse(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: String,
    val agentAccessAllowed: Boolean,
) {
    companion object {
        fun from(projection: WorkspaceSummaryProjection): WorkspaceResponse = WorkspaceResponse(
            workspaceId = projection.workspaceId,
            name = projection.name,
            description = projection.description,
            role = projection.role.name,
            agentAccessAllowed = projection.agentAccessAllowed,
        )
    }
}
