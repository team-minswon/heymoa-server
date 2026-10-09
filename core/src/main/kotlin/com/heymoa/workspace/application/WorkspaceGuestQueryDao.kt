package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import com.heymoa.workspace.application.dto.WorkspaceGuestProjection

interface WorkspaceGuestQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceGuestProjection>

    /**
     * `(displayName, id)` 오름차순 한 쪽. [limit] 이 없으면 [after] 뒤(없으면 처음부터)의 전건이다.
     * 한 건 더 읽어 `hasMore` 를 정한다.
     */
    fun findPageByWorkspaceId(workspaceId: String, limit: Int?, after: WorkspaceGuestCursor?): WorkspaceGuestListPage

    /** 그 임시 참여자가 참여자로 들어가 있는 회의 수. 삭제 전에 보여줄 영향 범위다. */
    fun countNotesByGuestId(guestId: String): Long
}
