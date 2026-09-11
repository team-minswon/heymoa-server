package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 사람이 할 일의 값을 통째로 바꿉니다. 기대 판이 다르면 충돌입니다.
 * 값이 같으면 판도 이력도 프로젝트 판도 그대로 둡니다. 회의에서 온 회의 라벨 담당은 그대로 두면 유지되고, 사람으로 바꿀 수 있습니다.
 */
@Service
class UpdateProjectTaskService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val assignees: AssigneeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: UpdateProjectTaskCommand): ProjectTaskResult {
        access.requireMember(command.workspaceId, command.userId)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        val task =
            knowledge.findTask(command.projectId, command.taskId) ?: throw ProjectKnowledgeItemNotFoundException()
        command.assignee?.let {
            if (it != task.assignee && !assignees.assignable(command.workspaceId, null, it)) {
                throw ProjectKnowledgeItemInvalidException()
            }
        }
        val next = ProjectTask.Values(command.content, command.taskStatus, command.assignee, command.due)
        if (task.revise(command.expectedRevision, next)) {
            knowledge.saveTaskRevision(ProjectTaskRevision.byMember(task, command.userId))
            project.advanceApproval()
            log.info(
                "할 일 수정 완료: userId={}, projectId={}, taskId={}, revision={}, approvalVersion={}",
                command.userId,
                command.projectId,
                command.taskId,
                task.revision,
                project.approvalVersion,
            )
        }
        return ProjectTaskResult.from(task, assignees.resolve(listOfNotNull(task.assignee)))
    }
}
