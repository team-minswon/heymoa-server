package com.heymoa.project.application.dto

import java.time.Instant

/** 조회 결과다. `@QueryProjection` 은 영속 모듈의 `ProjectRow` 가 갖고, 이 타입으로 옮겨 돌려준다. */
data class ProjectProjection(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
)
