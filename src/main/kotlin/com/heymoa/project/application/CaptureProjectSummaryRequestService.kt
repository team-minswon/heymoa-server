package com.heymoa.project.application

import com.heymoa.analysis.infra.ai.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class CaptureProjectSummaryRequestService(
    private val capture: CaptureProjectSummaryRequestHandler,
    private val properties: AnalysisProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        requestId: String,
        descriptionRevision: Long,
        approvalVersion: Long,
    ): String = retryOnCaptureRace(
        log,
        "요약",
        projectId,
        properties.captureRetryAttempts,
        properties.captureRetryBackoff,
    ) {
        capture(requestedBy, workspaceId, projectId, requestId, descriptionRevision, approvalVersion)
    }
}
