package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRegion
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CaptureMeetingAnalysisRequestService(
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requests: MeetingAnalysisRequestRepository,
) {
    operator fun invoke(
        userId: String,
        noteId: String,
        requestId: String,
        expectedReviewVersion: Long? = null,
        previousRequestId: String? = null,
        requestedRegions: List<MeetingAnalysisRegion> = MeetingAnalysisRegion.entries,
    ): String = try {
        capture(userId, noteId, requestId, expectedReviewVersion, previousRequestId, requestedRegions)
    } catch (error: DataIntegrityViolationException) {
        // 동시 INSERT에서 진 트랜잭션은 이미 롤백됐습니다. 저장된 요청이 있을 때만
        // 새 읽기에서 권한과 요청 소속을 재확인해 기존 본문으로 수렴합니다.
        if (requests.findById(requestId) == null) throw error
        capture(userId, noteId, requestId, expectedReviewVersion, previousRequestId, requestedRegions)
    }
}
