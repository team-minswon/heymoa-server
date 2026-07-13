package com.heymoa.project.application.dto

import com.heymoa.project.domain.Project
import java.time.Instant

data class ProjectResult(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun from(project: Project): ProjectResult = ProjectResult(
            projectId = requireNotNull(project.id) { "저장된 프로젝트 ID가 없습니다." },
            workspaceId = project.workspaceId,
            name = project.name,
            description = project.description,
            createdAt = project.createdAt,
            updatedAt = project.updatedAt,
        )
    }
}
