package com.heymoa.workspace.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "참여 워크스페이스 목록")
data class WorkspaceListResponse(
    @field:Schema(description = "기본 워크스페이스 우선 목록")
    val workspaces: List<WorkspaceResponse>,
)
