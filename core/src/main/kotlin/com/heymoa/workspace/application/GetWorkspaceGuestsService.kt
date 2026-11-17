package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceGuestsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestQueryDao: WorkspaceGuestQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        workspaceId: String,
        userId: String,
        limit: Int? = null,
        afterDisplayName: String? = null,
        afterGuestId: String? = null,
    ): WorkspaceGuestListPage {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        val after = if (afterDisplayName != null && afterGuestId != null) {
            WorkspaceGuestCursor(afterDisplayName, afterGuestId)
        } else {
            null
        }
        return workspaceGuestQueryDao.findPageByWorkspaceId(workspaceId, limit, after)
    }
}
