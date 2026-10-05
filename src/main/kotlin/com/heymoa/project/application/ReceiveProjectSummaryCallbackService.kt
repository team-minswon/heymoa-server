package com.heymoa.project.application

import com.heymoa.analysis.infra.AnalysisRequestMetrics
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisRejectReason
import com.heymoa.project.domain.ProjectSummaryCompletion
import com.heymoa.project.domain.ProjectSummarySourceType
import com.heymoa.project.domain.ProjectSummaryStatement
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import com.heymoa.project.infra.ai.ProjectSummaryRequestReader
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ReceiveProjectSummaryCallbackService(
    private val requests: ProjectAnalysisRequestRepository,
    private val projects: ProjectRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val statements: ProjectSummaryStatementRepository,
    private val inputs: ProjectSummaryRequestReader,
    private val lifecycle: ProjectAnalysisLifecycleLog,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveProjectSummaryCommand) {
        val projectId = requests.findProjectIdById(requestId) ?: throw ProjectNotFoundException()
        val project = projects.findById(projectId) ?: throw ProjectNotFoundException()
        projects.findByIdAndWorkspaceIdForUpdate(projectId, project.workspaceId) ?: throw ProjectNotFoundException()
        val request = requests.findByIdForUpdate(requestId) ?: throw ProjectNotFoundException()
        request.bindExecution(command.execution)
        request.callbackBody?.let {
            if (!requests.matchesCallback(requestId, command.callbackBody)) throw ProjectKnowledgeConflictException()
            return
        }
        val completion = command.completion
        if (completion is ProjectSummaryCompletion.Succeeded) {
            val source = inputs.read(request.requestBody)
            val approved = source.items.associateBy { it.reference }
            for (ref in completion.content.statements.flatMap { it.sources }) {
                val belongs = when (ref.type) {
                    ProjectSummarySourceType.DESCRIPTION ->
                        ref.revision == source.descriptionRevision &&
                            !source.description.isNullOrBlank()

                    ProjectSummarySourceType.APPROVED -> {
                        val item = approved[ref.item]
                        item != null && item.current && item.evidence.containsAll(ref.evidence)
                    }
                }
                if (!belongs) {
                    throw AiResultInvalidException(
                        requestId,
                        rules = listOf(ProjectAnalysisRejectReason.SOURCE_OUT_OF_SCOPE),
                    )
                }
            }
        }
        val summary = summaries.findByProjectId(projectId) ?: throw ProjectKnowledgeUnavailableException()
        // 한도를 넘긴 콜백도 그대로 수락한다 — 기록만 남긴다. 지각 판정은 스윕과 무관하게 여기서 직접 한다.
        if (request.recordLateCallback(properties.projectSummaryTimeout, clock.instant())) {
            afterCommit { metrics.lateCallback(AnalysisRequestMetrics.KIND_PROJECT) } // 롤백·재시도에 두 번 세지 않게
            lifecycle.lateCallback(requestId, projectId, request.expiredAt != null)
        }
        request.storeCallback(command.callbackBody)
        if (completion is ProjectSummaryCompletion.Succeeded) {
            statements.saveAll(completion.content.statements.map { ProjectSummaryStatement.of(requestId, it) })
        }
        summary.finish(request, completion)
        lifecycle.completed(
            requestId,
            projectId,
            command.execution.runId,
            summary.status,
            summary.generationRequestId == requestId,
        )
    }
}
