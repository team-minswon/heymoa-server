package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 할 일 만들기의 공유 자리입니다. 사람의 생성([CreateProjectTaskService])과 외부 에이전트의 생성(APP-1461)이 같은 멤버 확인·
 * 프로젝트 잠금·담당 검사·저장·이력을 지납니다. 트랜잭션은 부르는 쪽이 엽니다.
 */
@Component
class CreateProjectTaskHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val assignees: AssigneeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun create(command: CreateProjectTaskCommand): ProjectTaskResult {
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
            ProjectTaskRevision.byChange(
                command.changeSource,
                task,
                command.userId,
                project.approvalVersion,
                command.delegationId,
            ),
        )
        log.info(
            "할 일 생성 완료: userId={}, projectId={}, taskId={}, approvalVersion={}, changeSource={}",
            command.userId,
            command.projectId,
            task.id,
            project.approvalVersion,
            command.changeSource,
        )
        return ProjectTaskResult.from(
            task,
            project.name,
            assignees.resolve(listOfNotNull(task.assignee), command.workspaceId),
        )
    }
}
