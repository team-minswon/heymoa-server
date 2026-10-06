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
            // 새 heymoa-ai 는 옛 모양 요청에도 판 2 로 답하므로 그 반대만 막습니다. 판 2 요청을 옛 ai 가 처리하면 모양을 잘못 읽습니다
            MeetingAnalysisConflictReason.SCHEMA_VERSION to
                (scope.schemaVersion != null && receipt.schemaVersion == null),
        ) { MeetingAnalysisRequestConflictException(it) }
        return scope
    }

    /**
     * 옛 봉투는 요청 영역 칸과 대조합니다. 판 2 는 영역마다 이름이 붙어 순서에 뜻이 없으므로 집합으로 봅니다 — 종결 콜백은 요청한
     * 영역 전부, 중간 콜백은 그 일부이고, 같은 영역이 두 번 오면 안 됩니다.
     */
    private fun regionsMatch(receipt: MeetingAnalysisReceipt, requested: List<MeetingAnalysisRegion>): Boolean {
        receipt.requestedRegions?.let { return it == requested }
        val regions = receipt.regions.map { it.region }
        if (regions.distinct().size != regions.size) return false
        if (receipt.status == MeetingAnalysisStatus.TERMINAL) return regions.toSet() == requested.toSet()
        return requested.containsAll(regions)
    }
}
