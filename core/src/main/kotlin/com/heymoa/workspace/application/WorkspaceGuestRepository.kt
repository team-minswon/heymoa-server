package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceGuest

interface WorkspaceGuestRepository {
    fun save(guest: WorkspaceGuest): WorkspaceGuest

    fun findById(guestId: String): WorkspaceGuest?

    fun findAllByIdIn(guestIds: Collection<String>): List<WorkspaceGuest>

    fun findByIdForUpdate(guestId: String): WorkspaceGuest?

    fun findAllByWorkspaceIdAndIdIn(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest>

    fun findAllByWorkspaceIdAndIdInForUpdate(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest>

    fun delete(guest: WorkspaceGuest)
}
