package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.shared.application.reject
import com.heymoa.shared.domain.MeetingAnalysisRegion
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisSourceMatchHandler(private val reader: MeetingAnalysisRequestReadPort) {
    fun match(request: MeetingAnalysisRequest, receipt: MeetingAnalysisReceipt): MeetingAnalysisInputScope {
        val scope = reader.read(request.requestBody)
        reject(
            MeetingAnalysisConflictReason.REQUEST_ID to (receipt.requestId?.let { it != scope.requestId } ?: false),
            MeetingAnalysisConflictReason.NOTE to (receipt.noteId?.let { it != scope.noteId } ?: false),
            MeetingAnalysisConflictReason.PROJECT to (receipt.projectId?.let { it != scope.projectId } ?: false),
            MeetingAnalysisConflictReason.REQUESTED_REGIONS to !regionsMatch(receipt, scope.requestedRegions),
            // 새 heymoa-ai 는 옛 모양 요청에도 판 2 로 답하므로 그 반대만 막습니다
            MeetingAnalysisConflictReason.SCHEMA_VERSION to
                (scope.schemaVersion != null && receipt.schemaVersion == null),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }

    private fun regionsMatch(receipt: MeetingAnalysisReceipt, requested: List<MeetingAnalysisRegion>): Boolean {
        receipt.requestedRegions?.let { return it == requested }
        val regions = receipt.regions.map { it.region }
        if (regions.distinct().size != regions.size) return false
        if (receipt.status == MeetingAnalysisStatus.TERMINAL) return regions.toSet() == requested.toSet()
        return requested.containsAll(regions)
    }
}
