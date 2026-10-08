package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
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
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: UpdateProjectTaskCommand): ProjectTaskResult {
        access.requireMember(command.workspaceId, command.userId)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        val task =
            knowledge.findTask(command.projectId, command.taskId) ?: throw ProjectKnowledgeItemNotFoundException()
        val stored = task.assignee
        val assignee = keepLabel(stored, command.assignee)
        val next = ProjectTask.Values(command.content, command.taskStatus, assignee, command.due)
        // 판 충돌을 담당 검사보다 먼저 봅니다. 검사가 실패하면 트랜잭션이 되돌려 바꾼 값은 남지 않습니다
        val changed = task.revise(command.expectedRevision, next)
        if (assignee != null && assignee != stored && !assignees.assignable(command.workspaceId, null, assignee)) {
            throw ProjectKnowledgeItemInvalidException()
        }
        if (changed) {
            knowledge.saveTask(task)
            project.advanceApproval()
            projects.save(project)
            knowledge.saveTaskRevision(ProjectTaskRevision.byMember(task, command.userId, project.approvalVersion))
            events.publishEvent(ProjectKnowledgeChangedEvent(command.projectId, command.userId))
            log.info(
                "할 일 수정 완료: userId={}, projectId={}, taskId={}, revision={}, approvalVersion={}",
                command.userId,
                command.projectId,
                command.taskId,
                task.revision,
                project.approvalVersion,
            )
        }
        return ProjectTaskResult.from(task, project.name, assignees.resolve(listOfNotNull(task.assignee)))
    }

    /** 회의 라벨 담당은 조회에서 사람으로 풀려 나갑니다. 읽은 그 사람을 그대로 보내면 저장된 라벨을 유지합니다. */
    private fun keepLabel(stored: Assignee?, sent: Assignee?): Assignee? {
        if (stored == null || stored.person || sent == null || !sent.person) return sent
        val resolved = assignees.resolve(listOf(stored))[stored] as? ResolvedAssignee.Person
        return if (resolved != null && resolved.type == sent.type && resolved.id == sent.id) stored else sent
    }
}
