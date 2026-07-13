package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspacesService(private val workspaceQueryDao: WorkspaceQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<WorkspaceSummaryProjection> = workspaceQueryDao.findAllByUserId(userId)
}
