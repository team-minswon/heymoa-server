package com.heymoa.project.application

import com.heymoa.project.infra.persistence.ProjectAnalysisCaptureRace
import org.slf4j.LoggerFactory
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CaptureProjectSummaryRequestService(private val capture: CaptureProjectSummaryRequestHandler) {
    private val log = LoggerFactory.getLogger(javaClass)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        requestId: String,
        descriptionRevision: Long,
        approvalVersion: Long,
    ): String = try {
        capture(requestedBy, workspaceId, projectId, requestId, descriptionRevision, approvalVersion)
    } catch (error: ConcurrencyFailureException) {
        log.warn("프로젝트 요약 접수 경합 재시도: projectId={}, reason={}", projectId, error.javaClass.simpleName)
        capture(requestedBy, workspaceId, projectId, requestId, descriptionRevision, approvalVersion)
    } catch (error: DataIntegrityViolationException) {
        if (!ProjectAnalysisCaptureRace.matches(error)) throw error
        log.warn("프로젝트 요약 최초 저장 경합 재시도: projectId={}", projectId)
        capture(requestedBy, workspaceId, projectId, requestId, descriptionRevision, approvalVersion)
    }
}
