package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceMember
import org.springframework.data.jpa.repository.JpaRepository

interface WorkspaceMemberJpaRepository : JpaRepository<WorkspaceMember, String> {
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?
}
