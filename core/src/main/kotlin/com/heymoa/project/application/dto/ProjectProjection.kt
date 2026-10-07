package com.heymoa.project.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class ProjectProjection @QueryProjection constructor(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
)
