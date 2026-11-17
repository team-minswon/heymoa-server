package com.heymoa.project.application.dto

import java.time.Instant

data class ProjectProjection(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
)
