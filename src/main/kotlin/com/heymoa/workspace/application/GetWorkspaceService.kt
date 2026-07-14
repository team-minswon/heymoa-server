package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceService(private val workspaceQueryDao: WorkspaceQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): WorkspaceSummaryProjection =
        workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
}
