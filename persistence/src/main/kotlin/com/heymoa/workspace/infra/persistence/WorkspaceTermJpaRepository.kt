package com.heymoa.workspace.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface WorkspaceTermJpaRepository : JpaRepository<WorkspaceTermEntity, String> {
    fun findAllByWorkspaceIdOrderByIdAsc(workspaceId: String): List<WorkspaceTermEntity>

    fun findByWorkspaceIdAndNormalizedTerm(workspaceId: String, normalizedTerm: String): WorkspaceTermEntity?

    fun countByWorkspaceId(workspaceId: String): Int

    fun deleteByIdAndWorkspaceId(id: String, workspaceId: String)
}
