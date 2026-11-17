package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetOpenTasksService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val tasks: ProjectTaskQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String?,
        afterTaskId: String?,
        limit: Int,
    ): ProjectKnowledgePage<ProjectTaskResult> {
        access.requireMember(workspaceId, userId)
        if (projectId !=
            null
        ) {
            projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        }
        if (afterTaskId != null && !tasks.taskInScope(workspaceId, projectId, afterTaskId)) {
            throw ProjectKnowledgePageInvalidException()
        }
        return tasks.openTasks(workspaceId, projectId, afterTaskId, limit + 1).toKnowledgePage(limit) { it.taskId }
    }
}
