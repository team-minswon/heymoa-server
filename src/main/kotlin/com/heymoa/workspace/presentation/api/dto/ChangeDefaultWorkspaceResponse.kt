package com.heymoa.workspace.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "기본 워크스페이스 변경 결과")
data class ChangeDefaultWorkspaceResponse(
    @field:Schema(description = "적용된 워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
)
