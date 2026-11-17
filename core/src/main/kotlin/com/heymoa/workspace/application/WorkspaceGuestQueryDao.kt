package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import com.heymoa.workspace.application.dto.WorkspaceGuestProjection

interface WorkspaceGuestQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceGuestProjection>

    fun findPageByWorkspaceId(workspaceId: String, limit: Int?, after: WorkspaceGuestCursor?): WorkspaceGuestListPage

    fun countNotesByGuestId(guestId: String): Long
}
