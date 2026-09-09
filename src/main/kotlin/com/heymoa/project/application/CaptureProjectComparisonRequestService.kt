package com.heymoa.project.application

import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class CaptureProjectComparisonRequestService(private val capture: CaptureProjectComparisonRequestHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: CaptureProjectComparisonCommand): String =
        retryOnCaptureRace(log, "비교", command.projectId) { capture(command) }
}
