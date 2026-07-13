package com.heymoa.workspace.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@Schema(description = "기본 워크스페이스 변경 요청")
data class ChangeDefaultWorkspaceRequest(
    @field:NotBlank
    @field:Size(min = 13, max = 13)
    @field:Schema(description = "기본으로 지정할 워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
)
