package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import com.heymoa.common.domain.reject
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisSourceMatchHandler(
    private val reader: MeetingAnalysisRequestReader,
    private val previousResults: MeetingAnalysisPreviousResultHandler,
) {
    fun match(request: MeetingAnalysisRequest, receipt: MeetingAnalysisReceipt): MeetingAnalysisInputScope {
        val scope = reader.read(request.requestBody)
        val previous = previousResults.callback(scope.previousRunId)
        reject(
            MeetingAnalysisConflictReason.REQUEST_ID to (receipt.requestId != scope.requestId),
            MeetingAnalysisConflictReason.NOTE to (receipt.noteId != scope.noteId),
            MeetingAnalysisConflictReason.PROJECT to (receipt.projectId != scope.projectId),
            MeetingAnalysisConflictReason.REQUESTED_REGIONS to (receipt.requestedRegions != scope.requestedRegions),
            MeetingAnalysisConflictReason.PREVIOUS_RUN to (receipt.previousRunId != scope.previousRunId),
            MeetingAnalysisConflictReason.RETAINED_RESULTS to
                (receipt.retainedResults != previousResults.retained(previous, scope.requestedRegions)),
            MeetingAnalysisConflictReason.INPUT_VERSION to
                (previous != null && receipt.inputVersion != previous.inputVersion),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }
}
