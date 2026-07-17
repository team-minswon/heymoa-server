package com.heymoa.invitation.application

import com.heymoa.invitation.domain.WorkspaceInvitation

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun findByTokenDigest(tokenDigest: String): WorkspaceInvitation?

    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    fun findPendingByWorkspaceIdAndInviteeEmailForUpdate(
        workspaceId: String,
        inviteeEmail: String,
    ): WorkspaceInvitation?
}
