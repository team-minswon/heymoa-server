package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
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
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class PatchProjectTaskHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val assignees: AssigneeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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

    fun lock(userId: String, workspaceId: String, projectId: String, taskId: String): Pair<Project, ProjectTask> {
        access.requireMember(workspaceId, userId)
        val project = projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        val task = knowledge.findTask(projectId, taskId) ?: throw ProjectKnowledgeItemNotFoundException()
        return project to task
    }

    fun revise(project: Project, task: ProjectTask, command: UpdateProjectTaskCommand): ProjectTaskResult {
        val stored = task.assignee
        val assignee = keepLabel(stored, command.assignee)
        val next = ProjectTask.Values(command.content, command.taskStatus, assignee, command.due)
        val changed = task.revise(command.expectedRevision, next)
        if (assignee != null && assignee != stored && !assignees.assignable(command.workspaceId, null, assignee)) {
            throw ProjectKnowledgeItemInvalidException()
        }
        if (changed) {
            knowledge.saveTask(task)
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
                "할 일 수정 완료: userId={}, projectId={}, taskId={}, revision={}, approvalVersion={}, changeSource={}",
                command.userId,
                command.projectId,
                command.taskId,
                task.revision,
                project.approvalVersion,
                command.changeSource,
            )
        }
        return ProjectTaskResult.from(
            task,
            project.name,
            assignees.resolve(listOfNotNull(task.assignee), command.workspaceId),
        )
    }

    private fun keepLabel(stored: Assignee?, sent: Assignee?): Assignee? {
        if (stored == null || stored.person || sent == null || !sent.person) return sent
        val resolved = assignees.resolve(listOf(stored), workspaceId = null)[stored] as? ResolvedAssignee.Person
        return if (resolved != null && resolved.type == sent.type && resolved.id == sent.id) stored else sent
    }
}
