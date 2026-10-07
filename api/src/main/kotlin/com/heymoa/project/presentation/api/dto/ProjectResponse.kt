package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.project.application.dto.ProjectResult
import java.time.Instant

data class ProjectResponse(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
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
