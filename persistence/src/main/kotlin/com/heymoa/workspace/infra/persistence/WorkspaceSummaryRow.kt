package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [WorkspaceSummaryProjection] 으로 나간다. */
data class WorkspaceSummaryRow @QueryProjection constructor(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: WorkspaceMemberRole,
    val agentAccessAllowed: Boolean,
) {
    fun toProjection(): WorkspaceSummaryProjection = WorkspaceSummaryProjection(
        workspaceId = workspaceId,
        name = name,
        description = description,
        role = role,
        agentAccessAllowed = agentAccessAllowed,
    )
}
