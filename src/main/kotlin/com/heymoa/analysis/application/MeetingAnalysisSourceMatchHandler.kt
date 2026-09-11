package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import com.heymoa.common.domain.reject
import org.springframework.stereotype.Component

/** 영수증이 보관한 요청의 실행인지 봅니다. 요청은 이전 실행을 재사용하지 않으므로 이전 실행·재사용 결과가 실려 오면 어긋난 것입니다. */
@Component
class MeetingAnalysisSourceMatchHandler(private val reader: MeetingAnalysisRequestReader) {
    fun match(request: MeetingAnalysisRequest, receipt: MeetingAnalysisReceipt): MeetingAnalysisInputScope {
        val scope = reader.read(request.requestBody)
        reject(
            MeetingAnalysisConflictReason.REQUEST_ID to (receipt.requestId != scope.requestId),
            MeetingAnalysisConflictReason.NOTE to (receipt.noteId != scope.noteId),
            MeetingAnalysisConflictReason.PROJECT to (receipt.projectId != scope.projectId),
            MeetingAnalysisConflictReason.REQUESTED_REGIONS to (receipt.requestedRegions != scope.requestedRegions),
            MeetingAnalysisConflictReason.PREVIOUS_RUN to (receipt.previousRunId != null),
            MeetingAnalysisConflictReason.RETAINED_RESULTS to receipt.retainedResults.isNotEmpty(),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }
}
