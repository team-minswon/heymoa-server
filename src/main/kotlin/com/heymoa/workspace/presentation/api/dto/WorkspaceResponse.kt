package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "워크스페이스 목록 항목")
data class WorkspaceResponse(
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true)
    val description: String?,
    @field:Schema(description = "현재 사용자의 역할", allowableValues = ["ADMIN", "MEMBER"])
    val role: String,
    @field:Schema(description = "기본 워크스페이스 여부")
    val isDefault: Boolean,
) {
    companion object {
        fun from(projection: WorkspaceSummaryProjection): WorkspaceResponse = WorkspaceResponse(
            workspaceId = projection.workspaceId,
            name = projection.name,
            description = projection.description,
            role = projection.role.name,
            isDefault = projection.isDefault,
        )
    }
}
