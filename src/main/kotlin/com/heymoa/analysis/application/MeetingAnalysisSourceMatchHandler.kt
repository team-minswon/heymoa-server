package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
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
            "요청 ID" to (receipt.requestId != scope.requestId),
            "회의" to (receipt.noteId != scope.noteId),
            "프로젝트" to (receipt.projectId != scope.projectId),
            "요청 영역" to (receipt.requestedRegions != scope.requestedRegions),
            "이전 실행" to (receipt.previousRunId != scope.previousRunId),
            "보존 결과" to (receipt.retainedResults != previousResults.retained(previous, scope.requestedRegions)),
            "입력 버전" to (previous != null && receipt.inputVersion != previous.inputVersion),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }
}
