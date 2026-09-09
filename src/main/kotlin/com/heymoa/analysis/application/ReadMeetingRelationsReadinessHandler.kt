package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingRelationsReadiness
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import org.springframework.stereotype.Component

/**
 * 회의 확정 직전에 회의 안 관계 분석의 필수 결과가 있는지 봅니다. 그 노트의 최신 요청 하나만 봅니다 —
 * 더 새 요청이 아직 종결 전이면 기다려야 하고, 검토본 판이 그 뒤 바뀌었으면 다시 돌려야 합니다.
 * 부분 재생성이 이전 실행의 RELATIONS 결과를 유지(retained)한 것도 성공으로 칩니다.
 */
@Component
class ReadMeetingRelationsReadinessHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val bodies: MeetingAnalysisRequestReader,
    private val responses: MeetingAnalysisResponseReader,
) {
    operator fun invoke(noteId: String, reviewRevision: Long): MeetingRelationsReadiness {
        val request = requests.findLatestByNoteId(noteId) ?: return MeetingRelationsReadiness.ANALYSIS_MISSING
        val callback = request.callbackBody ?: return MeetingRelationsReadiness.ANALYSIS_PENDING
        if (bodies.read(request.requestBody).reviewRevision != reviewRevision) {
            return MeetingRelationsReadiness.REVIEW_STALE
        }
        val receipt = responses.readStored(callback)
        val succeeded = receipt.regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.SUCCEEDED
        } || receipt.retainedResults.any { it.region == MeetingAnalysisRegion.RELATIONS }
        return if (succeeded) MeetingRelationsReadiness.READY else MeetingRelationsReadiness.RELATIONS_NOT_SUCCEEDED
    }
}
