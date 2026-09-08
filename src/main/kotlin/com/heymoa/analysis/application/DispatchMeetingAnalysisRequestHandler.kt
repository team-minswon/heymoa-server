package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import org.springframework.stereotype.Component

@Component
class DispatchMeetingAnalysisRequestHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val api: HeymoaAiApi,
    private val record: RecordMeetingAnalysisResponseHandler,
) {
    operator fun invoke(requestId: String) {
        val body = requests.findById(requestId)?.requestBody ?: throw AnalysisJobNotFoundException()
        val response = api.createMeetingAnalysis(body)
        record(requestId, response)
    }
}
