package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectCommand
import com.heymoa.project.application.dto.ProjectResult
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateProjectCommand): ProjectResult {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        val project = Project.create(command.workspaceId, command.name, command.description)
        val result = ProjectResult.from(projectRepository.save(project))
        log.info(
            "프로젝트 생성 완료: userId={}, workspaceId={}, projectId={}",
            command.userId,
            command.workspaceId,
            result.projectId,
        )
        return result
    }
}
