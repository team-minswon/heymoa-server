package com.heymoa.workspace.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@Schema(description = "워크스페이스 정보 변경 요청")
data class UpdateWorkspaceRequest(
    @field:NotBlank
    @field:Size(max = 100)
    @field:Schema(description = "새 워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Size(max = 1_000)
    @field:Schema(description = "새 워크스페이스 설명", nullable = true)
    val description: String?,
)
