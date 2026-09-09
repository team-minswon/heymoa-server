package com.heymoa.project.application

import com.heymoa.project.application.dto.ReceiveProjectComparisonCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRejectReason
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import com.heymoa.project.infra.ai.ProjectComparisonRequestReader
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReceiveProjectComparisonCallbackService(
    private val requests: ProjectAnalysisRequestRepository,
    private val projects: ProjectRepository,
    private val lifecycle: ProjectAnalysisLifecycleLog,
    private val inputs: ProjectComparisonRequestReader,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveProjectComparisonCommand) {
        val projectId = requests.findProjectIdById(requestId) ?: throw ProjectNotFoundException()
        val project = projects.findById(projectId) ?: throw ProjectNotFoundException()
        projects.findByIdAndWorkspaceIdForUpdate(projectId, project.workspaceId) ?: throw ProjectNotFoundException()
        val request = requests.findByIdForUpdate(requestId) ?: throw ProjectNotFoundException()
        if (request.purpose != ProjectAnalysisPurpose.COMPARISON) throw ProjectKnowledgeConflictException()
        request.bindExecution(command.execution)
        if (request.callbackBody != null) {
            if (!requests.matchesCallback(requestId, command.callbackBody)) throw ProjectKnowledgeConflictException()
            return
        }
        command.claims?.let {
            if (!inputs.read(
                    request.requestBody,
                ).contains(
                    it,
                )
            ) {
                throw ProjectAnalysisResultInvalidException(ProjectAnalysisRejectReason.CLAIM_OUT_OF_SCOPE)
            }
        }
        request.storeCallback(command.callbackBody)
        lifecycle.comparisonCompleted(requestId, projectId, command.execution.runId, command.claims != null)
    }
}
