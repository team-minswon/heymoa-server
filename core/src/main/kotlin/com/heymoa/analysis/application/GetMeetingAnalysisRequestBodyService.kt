package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import org.springframework.stereotype.Service

/** 요청이 없거나(노트 삭제 포함) 흐름 상태가 분석 실패로 보는 요청은 404 입니다. ai 는 이 404 에서 메시지를 버립니다. */
@Service
class GetMeetingAnalysisRequestBodyService(
    private val requests: MeetingAnalysisRequestRepository,
    private val flow: ReadMeetingAnalysisFlowHandler,
) {
    operator fun invoke(requestId: String): String {
        val request = requests.findById(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        if (request.inputInvalidated || request.kind != MeetingAnalysisRequestKind.ANALYSIS) {
            throw MeetingAnalysisRequestNotFoundException()
        }
        val primary = requests.findLatestPrimaryByNoteId(request.noteId)
        val outsideCycle = primary != null && !request.isNotOlderThan(primary)
        val superseded = request.requestedRegions.all {
            requests.findLatestByNoteIdRequesting(request.noteId, it)?.id != requestId
        }
        if (outsideCycle || superseded || flow.statusOf(request) == MeetingAnalysisFlowStatus.ANALYSIS_FAILED) {
            throw MeetingAnalysisRequestNotFoundException()
        }
        return request.requestBody
    }
}
