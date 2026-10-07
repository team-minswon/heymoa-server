package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection

interface WorkspaceGuestQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceGuestProjection>

    /** 그 임시 참여자가 참여자로 들어가 있는 회의 수. 삭제 전에 보여줄 영향 범위다. */
    fun countNotesByGuestId(guestId: String): Long
}
