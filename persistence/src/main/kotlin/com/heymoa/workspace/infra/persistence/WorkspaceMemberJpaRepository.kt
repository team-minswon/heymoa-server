package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface WorkspaceMemberJpaRepository : JpaRepository<WorkspaceMemberEntity, String> {
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMemberEntity?

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select m from WorkspaceMemberEntity m where m.workspaceId = :workspaceId and m.userId = :userId")
    fun findByWorkspaceIdAndUserIdForShare(workspaceId: String, userId: String): WorkspaceMemberEntity?

    @Query("select m.userId from WorkspaceMemberEntity m where m.workspaceId = :workspaceId and m.userId in :userIds")
    fun findUserIds(workspaceId: String, userIds: Collection<String>): List<String>

    fun findAllByWorkspaceIdOrderByCreatedAtAscIdAsc(workspaceId: String): List<WorkspaceMemberEntity>

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    fun findFirstByWorkspaceIdAndRoleOrderByCreatedAtAscIdAsc(
        workspaceId: String,
        role: WorkspaceMemberRole,
    ): WorkspaceMemberEntity?
}
