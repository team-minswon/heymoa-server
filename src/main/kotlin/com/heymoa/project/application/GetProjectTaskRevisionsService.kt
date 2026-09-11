package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectTaskRevisionsService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val tasks: ProjectTaskQueryDao,
) {
    /** 할 일은 만들 때 판 1 이력을 남기므로, 이력이 없으면 이 프로젝트에 그 할 일이 없는 것입니다. */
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
