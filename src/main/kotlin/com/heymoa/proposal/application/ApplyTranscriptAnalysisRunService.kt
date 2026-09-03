package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import org.springframework.stereotype.Service

@Service
class ApplyTranscriptAnalysisRunService(
    private val startRunHandler: StartTranscriptAnalysisRunHandler,
    private val applyRunHandler: ApplyTranscriptAnalysisRunHandler,
    private val rejectRunHandler: RejectTranscriptAnalysisRunHandler,
) {
    operator fun invoke(command: ApplyTranscriptAnalysisRunCommand): TranscriptAnalysisRunResult {
        if (command.fromSequence < 1 || command.toSequence < command.fromSequence) {
            throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.SEQUENCE_RANGE_INVALID)
        }
        startRunHandler(command)
        return try {
            applyRunHandler(command)
        } catch (exception: TranscriptAnalysisApplyInvalidException) {
            rejectRunHandler(command.runId, exception.reason)
            throw exception
        }
    }
}
