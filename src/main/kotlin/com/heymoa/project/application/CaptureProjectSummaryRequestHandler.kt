package com.heymoa.project.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.project.domain.ProjectConceptSummary
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import com.heymoa.project.infra.ai.ProjectSummaryRequestWriter
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 개념 요약 요청을 보관합니다. 요청 행·요약 생성 중 표시·발행 이벤트를 같은 트랜잭션에 씁니다. 커밋되면 아웃박스가 큐로
 * 보내고 ai 가 본문을 되받아 가므로, 보관한 요청은 재배포에도 사라지지 않습니다.
 */
@Component
class CaptureProjectSummaryRequestHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val read: ReadProjectKnowledgeHandler,
    private val writer: ProjectSummaryRequestWriter,
    private val lifecycle: ProjectAnalysisLifecycleLog,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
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
        summary.begin(requestId)
        summaries.save(summary)
        val now = clock.instant()
        // 본문(전사)은 싣지 않는다. 큐와 DLQ 에 남는 것은 식별자뿐이어야 한다
        outbox.save(
            OutboxEvent.of(
                eventType = ProjectAnalysisOutboxEvent.PROJECT_ANALYSIS_REQUESTED.name,
                aggregateId = requestId,
                payload = mapOf("requestId" to requestId, "projectId" to projectId, "requestedAt" to now.toString()),
                now = now,
            ),
        )
        lifecycle.captured(requestId, projectId)
        return body
    }
}
