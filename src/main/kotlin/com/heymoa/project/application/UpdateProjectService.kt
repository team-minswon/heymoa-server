package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectResult
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: UpdateProjectCommand): ProjectResult {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        val project = projectRepository.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        val descriptionRevision = project.descriptionRevision
        project.update(command.name, command.description)
        if (project.descriptionRevision != descriptionRevision) {
            events.publishEvent(ProjectKnowledgeChangedEvent(command.projectId, command.userId))
        }
        val result = ProjectResult.from(project)
        log.info(
            "프로젝트 수정 완료: userId={}, workspaceId={}, projectId={}",
            command.userId,
            command.workspaceId,
            command.projectId,
        )
        return result
    }
}
