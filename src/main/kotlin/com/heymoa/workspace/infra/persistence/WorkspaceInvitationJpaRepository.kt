package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface WorkspaceInvitationJpaRepository : JpaRepository<WorkspaceInvitation, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): WorkspaceInvitation?

    fun existsByWorkspaceIdAndInviteeUserIdAndStatus(
        workspaceId: String,
        inviteeUserId: String,
        status: WorkspaceInvitationStatus,
    ): Boolean
}
