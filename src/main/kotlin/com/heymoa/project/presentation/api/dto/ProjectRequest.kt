package com.heymoa.project.presentation.api.dto

import com.heymoa.project.domain.Project
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@Schema(description = "프로젝트 생성 또는 변경 요청")
data class ProjectRequest(
    @field:NotBlank
    @field:Size(max = Project.MAX_NAME_LENGTH)
    @field:Schema(description = "프로젝트 이름", example = "모바일 앱 출시")
    val name: String,
    @field:Size(max = Project.MAX_DESCRIPTION_LENGTH)
    @field:Schema(description = "프로젝트 설명", nullable = true, example = "출시 회의와 후속 작업")
    val description: String?,
)
