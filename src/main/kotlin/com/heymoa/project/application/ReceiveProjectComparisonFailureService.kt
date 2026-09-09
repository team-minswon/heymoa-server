package com.heymoa.project.application

import com.heymoa.project.application.dto.ReceiveProjectComparisonFailureCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReceiveProjectComparisonFailureService(
    private val requests: ProjectAnalysisRequestRepository,
    private val projects: ProjectRepository,
    private val lifecycle: ProjectAnalysisLifecycleLog,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveProjectComparisonFailureCommand) {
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
        request.storeCallback(command.callbackBody)
        lifecycle.comparisonFailed(requestId, projectId, command.execution.runId)
    }
}
