package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.data.jpa.repository.JpaRepository

interface WorkspaceMemberJpaRepository : JpaRepository<WorkspaceMember, String> {
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    fun findFirstByUserIdAndWorkspaceIdNotOrderByCreatedAtAscIdAsc(
        userId: String,
        workspaceId: String,
    ): WorkspaceMember?
}
