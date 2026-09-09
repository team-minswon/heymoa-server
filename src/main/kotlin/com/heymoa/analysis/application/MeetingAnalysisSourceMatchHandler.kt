package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisSourceMatchHandler(
    private val reader: MeetingAnalysisRequestReader,
    private val previousResults: MeetingAnalysisPreviousResultHandler,
) {
    fun match(request: MeetingAnalysisRequest, receipt: MeetingAnalysisReceipt): MeetingAnalysisInputScope {
        val scope = reader.read(request.requestBody)
        val previous = previousResults.callback(scope.previousRunId)
        if (receipt.requestId != scope.requestId || receipt.noteId != scope.noteId ||
            receipt.projectId != scope.projectId || receipt.requestedRegions != scope.requestedRegions ||
            receipt.previousRunId != scope.previousRunId ||
            receipt.retainedResults != previousResults.retained(previous, scope.requestedRegions) ||
            (previous != null && receipt.inputVersion != previous.inputVersion)
        ) {
            throw MeetingAnalysisRequestConflictException()
        }
        return scope
    }
}
