package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class WorkspaceInvitationRepositoryImpl(
    private val workspaceInvitationJpaRepository: WorkspaceInvitationJpaRepository,
) : WorkspaceInvitationRepository {
    override fun save(invitation: WorkspaceInvitation): WorkspaceInvitation =
        workspaceInvitationJpaRepository.saveAndFlush(invitation)

    override fun findById(id: String): WorkspaceInvitation? = workspaceInvitationJpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByIdForUpdate(id)

    override fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByTokenDigestForUpdate(tokenDigest)

    override fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByWorkspaceIdAndInviteeEmailAndStatusForUpdate(
            workspaceId,
            inviteeEmail,
            WorkspaceInvitationStatus.PENDING,
        )

    override fun countCreatedByInviterSince(inviterUserId: String, since: Instant): Long =
        workspaceInvitationJpaRepository.countByInviterUserIdAndCreatedAtGreaterThanEqual(inviterUserId, since)

    override fun countCreatedByInviterForInviteeSince(
        inviterUserId: String,
        inviteeEmail: String,
        since: Instant,
    ): Long = workspaceInvitationJpaRepository.countByInviterUserIdAndInviteeEmailAndCreatedAtGreaterThanEqual(
        inviterUserId,
        inviteeEmail,
        since,
    )

    override fun countCreatedForInviteeSince(inviteeEmail: String, since: Instant): Long =
        workspaceInvitationJpaRepository.countByInviteeEmailAndCreatedAtGreaterThanEqual(inviteeEmail, since)
}
