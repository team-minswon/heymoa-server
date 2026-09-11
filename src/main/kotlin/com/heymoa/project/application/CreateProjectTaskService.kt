package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateProjectTaskService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateProjectTaskCommand): ProjectTaskResult {
        access.requireMember(command.workspaceId, command.userId)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        val task = knowledge.saveTask(
            ProjectTask.create(
                command.projectId,
                command.content,
                assigneeText = command.assigneeText,
                dueText = command.dueText,
            ),
        )
        knowledge.saveTaskRevision(ProjectTaskRevision.byMember(task, command.userId))
        project.advanceApproval()
        log.info(
            "할 일 생성 완료: userId={}, projectId={}, taskId={}, approvalVersion={}",
            command.userId,
            command.projectId,
            task.id,
            project.approvalVersion,
        )
        return ProjectTaskResult.from(task)
    }
}
