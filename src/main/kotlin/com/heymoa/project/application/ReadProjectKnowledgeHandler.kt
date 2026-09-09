package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

@Component
class ReadProjectKnowledgeHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val dao: ProjectKnowledgeQueryDao,
) {
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
    ): ProjectKnowledgeSnapshot {
        access.requireMember(workspaceId, userId)
        val project = projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        if (approvalVersion != null &&
            project.approvalVersion != approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        return ProjectKnowledgeSnapshot(
            projectId,
            project.description,
            project.descriptionRevision,
            project.approvalVersion,
            dao.items(projectId),
            dao.relations(projectId),
            dao.evidence(projectId),
        )
    }
}
