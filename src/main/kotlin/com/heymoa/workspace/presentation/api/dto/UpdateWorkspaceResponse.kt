package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.UpdateWorkspaceResult

data class UpdateWorkspaceResponse(val workspaceId: String, val name: String, val description: String?) {
    companion object {
        fun from(result: UpdateWorkspaceResult): UpdateWorkspaceResponse = UpdateWorkspaceResponse(
            workspaceId = result.workspaceId,
            name = result.name,
            description = result.description,
        )
    }
}
