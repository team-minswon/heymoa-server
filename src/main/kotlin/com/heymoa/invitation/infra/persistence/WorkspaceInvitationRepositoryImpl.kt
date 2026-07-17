package com.heymoa.invitation.infra.persistence

import com.heymoa.invitation.application.WorkspaceInvitationRepository
import com.heymoa.invitation.domain.WorkspaceInvitation
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceInvitationRepositoryImpl(private val jpaRepository: WorkspaceInvitationJpaRepository) :
    WorkspaceInvitationRepository {
    override fun save(invitation: WorkspaceInvitation): WorkspaceInvitation = jpaRepository.save(invitation)

    override fun findById(id: String): WorkspaceInvitation? = jpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): WorkspaceInvitation? = jpaRepository.findByIdForUpdate(id)

    override fun findByTokenDigest(tokenDigest: String): WorkspaceInvitation? =
        jpaRepository.findByTokenDigest(tokenDigest)

    override fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation? =
        jpaRepository.findByTokenDigestForUpdate(tokenDigest)

    override fun findPendingByWorkspaceIdAndInviteeEmailForUpdate(
        workspaceId: String,
        inviteeEmail: String,
    ): WorkspaceInvitation? = jpaRepository.findPendingByWorkspaceIdAndInviteeEmailForUpdate(
        workspaceId,
        inviteeEmail,
    )
}
