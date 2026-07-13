package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.UpdateWorkspaceResult
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "변경된 워크스페이스 정보")
data class UpdateWorkspaceResponse(
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true)
    val description: String?,
) {
    companion object {
        fun from(result: UpdateWorkspaceResult): UpdateWorkspaceResponse = UpdateWorkspaceResponse(
            workspaceId = result.workspaceId,
            name = result.name,
            description = result.description,
        )
    }
}
