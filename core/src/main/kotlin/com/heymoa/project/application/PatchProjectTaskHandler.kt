package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.application.Patched
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 할 일 수정의 공유 자리입니다. 사람의 수정([UpdateProjectTaskService], 값 통째로·기대 판)과 에이전트의 수정([invoke], 바꾼
 * 필드만·지금 판)이 같은 잠금·담당 검사·저장·이력을 지납니다.
 */
@Component
class PatchProjectTaskHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val assignees: AssigneeHandler,
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 프로젝트를 잠근 채 최신 값을 읽어 보낸 필드만 얹고, 그 시점의 판으로 저장합니다. 그사이 사람이 고친 다른 필드는 남습니다.
     * 같은 필드를 사람도 고쳤으면 에이전트 값이 이기고 그 필드 이름이 `overwritten` 에 실립니다.
     */
    @Transactional
    operator fun invoke(command: PatchProjectTaskCommand): Patched<ProjectTaskResult> {
        val (project, task) = lock(command.userId, command.workspaceId, command.projectId, command.taskId)
        val overwritten = listOfNotNull(
            command.content?.overwritten(task.content),
            command.taskStatus?.overwritten(task.taskStatus),
            command.assignee?.overwritten(assignees.shown(task.assignee)),
            command.due?.overwritten(task.due),
        )
        val update = UpdateProjectTaskCommand(
            command.userId,
            command.workspaceId,
            command.projectId,
            command.taskId,
            task.revision,
            command.content?.value ?: task.content,
            command.taskStatus?.value ?: task.taskStatus,
            if (command.assignee != null) command.assignee.value else task.assignee,
            if (command.due != null) command.due.value else task.due,
            ProjectTaskChangeSource.AGENT_CHAT,
        )
        return Patched(revise(project, task, update), overwritten)
    }

    /** 멤버인지 보고 프로젝트를 잠근 뒤 할 일을 읽습니다. 같은 프로젝트의 할 일 생성·수정·확정이 이 잠금에서 줄을 섭니다. */
    fun lock(userId: String, workspaceId: String, projectId: String, taskId: String): Pair<Project, ProjectTask> {
        access.requireMember(workspaceId, userId)
        val project = projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        val task = knowledge.findTask(projectId, taskId) ?: throw ProjectKnowledgeItemNotFoundException()
        return project to task
    }

    /**
     * 잠근 할 일을 [command] 의 값으로 바꾸고 할 일·프로젝트를 저장합니다. 기대 판이 다르면 충돌이고, 값이 같으면 판도 이력도
     * 프로젝트 판도 그대로 둡니다. 회의에서 온 회의 라벨 담당은 그대로 두면 유지되고, 사람으로 바꿀 수 있습니다.
     */
    fun revise(project: Project, task: ProjectTask, command: UpdateProjectTaskCommand): ProjectTaskResult {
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
            knowledge.saveTaskRevision(
                ProjectTaskRevision.byChange(command.changeSource, task, command.userId, project.approvalVersion),
            )
            events.publishEvent(ProjectKnowledgeChangedEvent(command.projectId, command.userId))
            log.info(
                "할 일 수정 완료: userId={}, projectId={}, taskId={}, revision={}, approvalVersion={}, changeSource={}",
                command.userId,
                command.projectId,
                command.taskId,
                task.revision,
                project.approvalVersion,
                command.changeSource,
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
