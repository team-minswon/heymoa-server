package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectResult
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(command: UpdateProjectCommand): ProjectResult {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        val project = projectRepository.findByIdAndWorkspaceId(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        project.update(command.name, command.description)
        return ProjectResult.from(project)
    }
}
