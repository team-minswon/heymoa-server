package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStatus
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
            MeetingAnalysisConflictReason.REQUESTED_REGIONS to !regionsMatch(receipt, scope.requestedRegions),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }

    /** 옛 봉투는 요청 영역 칸과, 판 2 종결 콜백은 영역 목록 전체와, 판 2 중간 콜백은 요청 순서를 지킨 일부인지 대조합니다. */
    private fun regionsMatch(receipt: MeetingAnalysisReceipt, requested: List<MeetingAnalysisRegion>): Boolean {
        receipt.requestedRegions?.let { return it == requested }
        val regions = receipt.regions.map { it.region }
        if (receipt.status == MeetingAnalysisStatus.TERMINAL) return regions == requested
        val order = regions.map { requested.indexOf(it) }
        return order.none { it < 0 } && order.zipWithNext().all { (a, b) -> a < b }
    }
}
