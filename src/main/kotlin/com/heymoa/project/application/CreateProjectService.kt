package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectCommand
import com.heymoa.project.application.dto.ProjectResult
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(command: CreateProjectCommand): ProjectResult {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        val project = Project.create(command.workspaceId, command.name, command.description)
        return ProjectResult.from(projectRepository.save(project))
    }
}
