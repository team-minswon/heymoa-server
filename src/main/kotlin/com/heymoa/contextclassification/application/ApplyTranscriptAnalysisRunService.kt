package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunResult
import com.heymoa.contextclassification.application.exception.ContextApplyInvalidException
import org.springframework.stereotype.Service

@Service
class ApplyTranscriptAnalysisRunService(
    private val startRunHandler: StartTranscriptAnalysisRunHandler,
    private val applyRunHandler: ApplyTranscriptAnalysisRunHandler,
    private val rejectRunHandler: RejectTranscriptAnalysisRunHandler,
) {
    operator fun invoke(command: ApplyTranscriptAnalysisRunCommand): TranscriptAnalysisRunResult {
        startRunHandler(command)
        return try {
            applyRunHandler(command)
        } catch (exception: ContextApplyInvalidException) {
            rejectRunHandler(command.runId, exception.reason)
            throw exception
        }
    }
}
