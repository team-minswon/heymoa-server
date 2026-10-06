package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import com.heymoa.common.application.reject
import org.springframework.stereotype.Component

/** 영수증이 보관한 요청의 실행인지 봅니다. */
@Component
class MeetingAnalysisSourceMatchHandler(private val reader: MeetingAnalysisRequestReader) {
    fun match(request: MeetingAnalysisRequest, receipt: MeetingAnalysisReceipt): MeetingAnalysisInputScope {
        val scope = reader.read(request.requestBody)
        reject(
            MeetingAnalysisConflictReason.REQUEST_ID to (receipt.requestId?.let { it != scope.requestId } ?: false),
            MeetingAnalysisConflictReason.NOTE to (receipt.noteId?.let { it != scope.noteId } ?: false),
            MeetingAnalysisConflictReason.PROJECT to (receipt.projectId?.let { it != scope.projectId } ?: false),
            MeetingAnalysisConflictReason.REQUESTED_REGIONS to
                ((receipt.requestedRegions ?: receipt.regions.map { it.region }) != scope.requestedRegions),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }
}
