package com.heymoa.project.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "프로젝트 목록")
data class ProjectListResponse(
    @field:Schema(description = "최신순 프로젝트 목록")
    val projects: List<ProjectResponse>,
)
