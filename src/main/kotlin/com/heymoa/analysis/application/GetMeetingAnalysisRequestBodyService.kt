package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.infra.ai.AnalysisProperties
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * heymoa-ai 가 큐에서 받은 요청 ID 로 보관한 본문을 되받는다. 노트를 지우면 요청 행이 CASCADE 로 같이 사라지므로
 * 요청이 없는 것과 노트가 없는 것이 같은 404 다.
 *
 * 흐름 상태가 이미 분석 실패로 보는 요청 — 새 요청에 밀렸거나 상한을 넘긴 것 — 도 404 다. 화면이 실패라 사용자가
 * 다시 요청하는데 옛 요청까지 돌면 LLM 을 두 번 돌리고 밀린 큐를 더 밀기 때문이다. ai 는 이 404 에서 메시지를 버린다.
 */
@Service
class GetMeetingAnalysisRequestBodyService(
    private val requests: MeetingAnalysisRequestRepository,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    operator fun invoke(requestId: String): String {
        val request = requests.findById(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        val superseded = requests.findLatestByNoteId(request.noteId)?.id != requestId
        if (superseded || request.expired(properties.requestTimeout, clock.instant())) {
            throw MeetingAnalysisRequestNotFoundException()
        }
        return request.requestBody
    }
}
