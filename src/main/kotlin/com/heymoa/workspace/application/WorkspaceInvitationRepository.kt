package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun existsPending(workspaceId: String, inviteeUserId: String): Boolean
}
