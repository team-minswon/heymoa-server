package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectConceptSummaryResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ReadProjectConceptSummaryService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val summaries: ProjectConceptSummaryRepository,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
    ): ProjectConceptSummaryResult {
        access.requireMember(workspaceId, requestedBy)
        val project = projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        if (approvalVersion != null &&
            approvalVersion != project.approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        val stored = summaries.findByProjectId(projectId)
        val success = stored?.lastSuccess
        return ProjectConceptSummaryResult(
            projectId,
            project.descriptionRevision,
            project.approvalVersion,
            stored?.status ?: ProjectConceptSummaryStatus.NOT_REQUESTED,
            stored?.generation,
            success,
            success?.let {
                it.descriptionRevision != project.descriptionRevision ||
                    it.approvalVersion != project.approvalVersion
            },
        )
    }
}
