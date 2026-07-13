package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.project.application.dto.ProjectResult
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "프로젝트 정보")
data class ProjectResponse(
    @field:Schema(description = "프로젝트 ID", example = "0HZX2K7M9Q4AD")
    val projectId: String,
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "프로젝트 이름", example = "모바일 앱 출시")
    val name: String,
    @field:Schema(description = "프로젝트 설명", nullable = true)
    val description: String?,
    @field:Schema(description = "생성 시각")
    val createdAt: Instant,
    @field:Schema(description = "수정 시각")
    val updatedAt: Instant,
) {
    companion object {
        fun from(result: ProjectResult): ProjectResponse = ProjectResponse(
            projectId = result.projectId,
            workspaceId = result.workspaceId,
            name = result.name,
            description = result.description,
            createdAt = result.createdAt,
            updatedAt = result.updatedAt,
        )

        fun from(projection: ProjectProjection): ProjectResponse = ProjectResponse(
            projectId = projection.projectId,
            workspaceId = projection.workspaceId,
            name = projection.name,
            description = projection.description,
            createdAt = projection.createdAt,
            updatedAt = projection.updatedAt,
        )
    }
}
