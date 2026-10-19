package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import org.springframework.stereotype.Service

/**
 * heymoa-ai 가 큐에서 받은 요청 ID 로 보관한 본문을 되받는다. 노트를 지우면 요청 행이 CASCADE 로 같이 사라지므로
 * 요청이 없는 것과 노트가 없는 것이 같은 404 다.
 *
 * 흐름 상태가 분석 실패로 보는 요청 — 새 요청에 밀렸거나, 상한을 넘겼거나, 실패 콜백·거절로 끝난 것 — 도 404 다.
 * 화면이 실패라 사용자가 다시 요청하는데 옛 요청까지 돌면 LLM 을 두 번 돌리고 밀린 큐를 더 밀기 때문이다.
 * ai 는 이 404 에서 메시지를 버린다.
 */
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
        // ponytail: 최신은 앱이 매긴 created_at 순이다. 인스턴스 시계가 재요청 간격(초)보다 크게 어긋나면 새 요청이 밀린
        // 것으로 보여 버려진다. 흐름 상태도 같은 순서를 쓰니 화면과는 어긋나지 않는다. 필요해지면 DB 가 매기는 순서로 바꾼다
        // 구형 A(SUMMARY·RELATIONS)의 관계만 새 B가 대체해도 요약은 실행해야 합니다.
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
