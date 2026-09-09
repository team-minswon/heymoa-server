package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class RecordMeetingAnalysisResponseHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val source: MeetingAnalysisSourceMatchHandler,
    private val lifecycle: MeetingAnalysisLifecycleLog,
) {
    @Transactional
    operator fun invoke(requestId: String, response: MeetingAnalysisReceipt) {
        val request = requests.findByIdForUpdate(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        source.match(request, response)
        val firstBinding = request.runId == null
        request.bindExecution(response.runId, response.inputVersion)
        if (firstBinding) lifecycle.bound(requestId, request.noteId, response.runId)
        // 200 TERMINAL도 callback 본문 저장을 대신하지 않습니다.
    }
}
