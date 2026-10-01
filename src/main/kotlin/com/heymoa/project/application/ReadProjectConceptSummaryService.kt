package com.heymoa.project.application

import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.project.application.dto.ProjectConceptSummaryResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ReadProjectConceptSummaryService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val summaries: ProjectConceptSummaryQueryDao,
    private val clock: Clock,
    private val properties: AnalysisProperties,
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
        val stored = summaries.find(projectId)
        val success = stored?.lastSuccess
        // 읽기만 바꾼다 — 행은 GENERATING 이라 시한 뒤에 온 정상 콜백도 받고, 새 요청은 begin 이 덮어쓴다.
        val expired = stored?.status == ProjectConceptSummaryStatus.GENERATING &&
            stored.generationRequestedAt?.let { properties.projectSummaryExpired(it, clock.instant()) } == true
        return ProjectConceptSummaryResult(
            projectId,
            project.descriptionRevision,
            project.approvalVersion,
            if (expired) {
                ProjectConceptSummaryStatus.FAILED
            } else {
                stored?.status
                    ?: ProjectConceptSummaryStatus.NOT_REQUESTED
            },
            if (expired) stored?.generation?.copy(errorCode = TIMEOUT_ERROR_CODE) else stored?.generation,
            success,
            success?.let {
                it.descriptionRevision != project.descriptionRevision ||
                    it.approvalVersion != project.approvalVersion
            },
        )
    }

    private companion object {
        const val TIMEOUT_ERROR_CODE = "REQUEST_TIMEOUT"
    }
}
