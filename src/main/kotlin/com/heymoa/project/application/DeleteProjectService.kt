package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        val project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        projectRepository.delete(project)
    }
}
