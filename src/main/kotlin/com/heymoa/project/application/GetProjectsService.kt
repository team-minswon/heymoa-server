package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectQueryDao: ProjectQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<ProjectProjection> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return projectQueryDao.findAllByWorkspaceId(workspaceId)
    }
}
