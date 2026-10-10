package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateProjectTaskService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val assignees: AssigneeHandler,
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateProjectTaskCommand): ProjectTaskResult {
        access.requireMember(command.workspaceId, command.userId)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        command.assignee?.let {
            if (!assignees.assignable(command.workspaceId, null, it)) throw ProjectKnowledgeItemInvalidException()
        }
        val task = knowledge.saveTask(
            ProjectTask.create(command.projectId, command.content, assignee = command.assignee, due = command.due),
        )
        project.advanceApproval()
        projects.save(project)
        knowledge.saveTaskRevision(
            ProjectTaskRevision.byChange(command.changeSource, task, command.userId, project.approvalVersion),
        )
        events.publishEvent(ProjectKnowledgeChangedEvent(command.projectId, command.userId))
        log.info(
            "할 일 생성 완료: userId={}, projectId={}, taskId={}, approvalVersion={}",
            command.userId,
            command.projectId,
            task.id,
            project.approvalVersion,
        )
        return ProjectTaskResult.from(task, project.name, assignees.resolve(listOfNotNull(task.assignee)))
    }
}
