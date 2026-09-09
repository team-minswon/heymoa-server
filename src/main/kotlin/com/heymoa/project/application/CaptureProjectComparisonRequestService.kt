package com.heymoa.project.application

import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.infra.persistence.ProjectAnalysisCaptureRace
import org.slf4j.LoggerFactory
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CaptureProjectComparisonRequestService(private val capture: CaptureProjectComparisonRequestHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: CaptureProjectComparisonCommand): String = try {
        capture(command)
    } catch (error: ConcurrencyFailureException) {
        log.warn("프로젝트 비교 접수 경합 재시도: projectId={}, reason={}", command.projectId, error.javaClass.simpleName)
        capture(command)
    } catch (error: DataIntegrityViolationException) {
        if (!ProjectAnalysisCaptureRace.matches(error)) throw error
        log.warn("프로젝트 비교 최초 저장 경합 재시도: projectId={}", command.projectId)
        capture(command)
    }
}
