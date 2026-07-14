package com.heymoa.workspace.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank

@Schema(description = "워크스페이스 생성 요청")
data class CreateWorkspaceRequest(
    @field:NotBlank
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true, example = "제품 회의와 인터뷰 기록")
    val description: String? = null,
)
