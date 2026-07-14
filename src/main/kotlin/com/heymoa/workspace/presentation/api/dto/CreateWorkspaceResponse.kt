package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "생성된 워크스페이스 정보")
data class CreateWorkspaceResponse(
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true)
    val description: String?,
    @field:Schema(description = "생성자의 역할", allowableValues = ["ADMIN"])
    val role: String,
    @field:Schema(description = "기본 워크스페이스 여부", example = "false")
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
