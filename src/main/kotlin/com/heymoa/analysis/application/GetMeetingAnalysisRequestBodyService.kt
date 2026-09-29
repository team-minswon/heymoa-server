package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import org.springframework.stereotype.Service

/**
 * heymoa-ai 가 큐에서 받은 요청 ID 로 보관한 본문을 되받는다. 노트를 지우면 요청 행이 CASCADE 로 같이 사라지므로
 * 요청이 없는 것과 노트가 없는 것이 같은 404 다.
 */
@Service
class GetMeetingAnalysisRequestBodyService(private val requests: MeetingAnalysisRequestRepository) {
    operator fun invoke(requestId: String): String =
        requests.findById(requestId)?.requestBody ?: throw MeetingAnalysisRequestNotFoundException()
}
