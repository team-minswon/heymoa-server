package com.heymoa.project.infra.persistence

import com.heymoa.project.application.dto.ProjectProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class ProjectRow @QueryProjection constructor(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun toProjection() = ProjectProjection(projectId, workspaceId, name, description, createdAt, updatedAt)
}
