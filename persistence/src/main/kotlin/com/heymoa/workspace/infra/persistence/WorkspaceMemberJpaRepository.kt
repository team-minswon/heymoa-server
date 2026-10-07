package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.data.jpa.repository.JpaRepository

interface WorkspaceMemberJpaRepository : JpaRepository<WorkspaceMemberEntity, String> {
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMemberEntity?

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long
}
