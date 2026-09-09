package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class RecordProjectAnalysisResponseHandler(
    private val requests: ProjectAnalysisRequestRepository,
    private val lifecycle: ProjectAnalysisLifecycleLog,
) {
    @Transactional
    operator fun invoke(requestId: String, execution: ProjectAnalysisExecution) {
        val request = requests.findByIdForUpdate(requestId) ?: throw ProjectNotFoundException()
        val firstBinding = request.runId == null
        request.bindExecution(execution)
        if (firstBinding) lifecycle.bound(requestId, request.projectId, execution.runId)
    }
}
