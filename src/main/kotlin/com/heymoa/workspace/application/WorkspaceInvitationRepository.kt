package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation?
}
