package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunResult
import com.heymoa.contextclassification.application.exception.ContextApplyInvalidException
import com.heymoa.contextclassification.domain.ContextApplyRejectReason
import org.springframework.stereotype.Service

@Service
class ApplyTranscriptAnalysisRunService(
    private val startRunHandler: StartTranscriptAnalysisRunHandler,
    private val applyRunHandler: ApplyTranscriptAnalysisRunHandler,
    private val rejectRunHandler: RejectTranscriptAnalysisRunHandler,
) {
    operator fun invoke(command: ApplyTranscriptAnalysisRunCommand): TranscriptAnalysisRunResult {
        if (command.fromSequence < 1 || command.toSequence < command.fromSequence) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.SEQUENCE_RANGE_INVALID)
        }
        startRunHandler(command)
        return try {
            applyRunHandler(command)
        } catch (exception: ContextApplyInvalidException) {
            rejectRunHandler(command.runId, exception.reason)
            throw exception
        }
    }
}
