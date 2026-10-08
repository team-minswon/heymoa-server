package com.heymoa.project.infra.persistence

import com.heymoa.project.application.dto.ProjectProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [ProjectProjection] 으로 나간다. */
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
