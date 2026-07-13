package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectQueryDao: ProjectQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, projectId: String): ProjectProjection {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return projectQueryDao.findByWorkspaceIdAndProjectId(workspaceId, projectId)
            ?: throw ProjectNotFoundException()
    }
}
