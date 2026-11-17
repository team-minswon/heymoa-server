package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectTaskRevisionsService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val tasks: ProjectTaskQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        taskId: String,
    ): List<ProjectTaskRevisionResult> {
        access.requireMember(workspaceId, userId)
        projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        return tasks.revisions(projectId, taskId).ifEmpty { throw ProjectKnowledgeItemNotFoundException() }
    }
}
