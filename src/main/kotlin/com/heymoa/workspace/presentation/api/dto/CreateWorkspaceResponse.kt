package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.CreateWorkspaceResult

data class CreateWorkspaceResponse(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: String,
    val isDefault: Boolean,
) {
    companion object {
        fun from(result: CreateWorkspaceResult): CreateWorkspaceResponse = CreateWorkspaceResponse(
            workspaceId = result.workspaceId,
            name = result.name,
            description = result.description,
            role = result.role.name,
            isDefault = result.isDefault,
        )
    }
}
