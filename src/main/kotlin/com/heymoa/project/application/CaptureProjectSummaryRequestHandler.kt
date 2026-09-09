package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.project.domain.ProjectConceptSummary
import com.heymoa.project.domain.ProjectSummaryGeneration
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import com.heymoa.project.infra.ai.ProjectSummaryRequestWriter
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class CaptureProjectSummaryRequestHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val read: ReadProjectKnowledgeHandler,
    private val writer: ProjectSummaryRequestWriter,
    private val lifecycle: ProjectAnalysisLifecycleLog,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        requestId: String,
        descriptionRevision: Long,
        approvalVersion: Long,
    ): String {
        access.requireMember(workspaceId, requestedBy)
        val project =
            projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) ?: throw ProjectNotFoundException()
        requests.findById(requestId)?.let {
            if (it.projectId != projectId || it.requestedBy != requestedBy ||
                it.purpose != ProjectAnalysisPurpose.CONCEPT_SUMMARY ||
                it.descriptionRevision != descriptionRevision || it.approvalVersion != approvalVersion
            ) {
                throw ProjectKnowledgeConflictException()
            }
            return it.requestBody
        }
        if (project.descriptionRevision != descriptionRevision || project.approvalVersion != approvalVersion) {
            throw ProjectKnowledgeConflictException()
        }
        val source = read(requestedBy, workspaceId, projectId, approvalVersion)
        val body = writer.write(requestId, source)
        requests.save(
            ProjectAnalysisRequest.create(
                requestId,
                projectId,
                requestedBy,
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                descriptionRevision,
                approvalVersion,
                body,
            ),
        )
        val summary = summaries.findByProjectId(projectId) ?: ProjectConceptSummary.create(projectId)
        summary.begin(ProjectSummaryGeneration(requestId, descriptionRevision, approvalVersion))
        summaries.save(summary)
        lifecycle.captured(requestId, projectId)
        return body
    }
}
