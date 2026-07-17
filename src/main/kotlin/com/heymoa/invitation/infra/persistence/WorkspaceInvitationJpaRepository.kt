package com.heymoa.invitation.infra.persistence

import com.heymoa.invitation.domain.WorkspaceInvitation
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface WorkspaceInvitationJpaRepository : JpaRepository<WorkspaceInvitation, String> {
    fun findByTokenDigest(tokenDigest: String): WorkspaceInvitation?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.id = :id")
    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.tokenDigest = :tokenDigest")
    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select i
        from WorkspaceInvitation i
        where i.workspaceId = :workspaceId
          and i.inviteeEmail = :inviteeEmail
          and i.status = com.heymoa.invitation.domain.WorkspaceInvitationStatus.PENDING
        """,
    )
    fun findPendingByWorkspaceIdAndInviteeEmailForUpdate(
        workspaceId: String,
        inviteeEmail: String,
    ): WorkspaceInvitation?
}
