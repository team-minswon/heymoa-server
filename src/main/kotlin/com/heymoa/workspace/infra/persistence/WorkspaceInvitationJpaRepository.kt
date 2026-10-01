package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface WorkspaceInvitationJpaRepository : JpaRepository<WorkspaceInvitation, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): WorkspaceInvitation?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.tokenDigest = :tokenDigest")
    fun findByTokenDigestForUpdate(@Param("tokenDigest") tokenDigest: String): WorkspaceInvitation?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "select i from WorkspaceInvitation i " +
            "where i.workspaceId = :workspaceId and i.inviteeEmail = :inviteeEmail and i.status = :status",
    )
    fun findByWorkspaceIdAndInviteeEmailAndStatusForUpdate(
        @Param("workspaceId") workspaceId: String,
        @Param("inviteeEmail") inviteeEmail: String,
        @Param("status") status: WorkspaceInvitationStatus,
    ): WorkspaceInvitation?

    fun countByInviterUserIdAndCreatedAtGreaterThanEqual(inviterUserId: String, since: Instant): Long

    fun countByInviterUserIdAndInviteeEmailAndCreatedAtGreaterThanEqual(
        inviterUserId: String,
        inviteeEmail: String,
        since: Instant,
    ): Long

    fun countByInviteeEmailAndCreatedAtGreaterThanEqual(inviteeEmail: String, since: Instant): Long
}
