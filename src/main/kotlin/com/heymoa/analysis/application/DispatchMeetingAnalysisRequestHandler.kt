package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import org.springframework.stereotype.Component

@Component
class DispatchMeetingAnalysisRequestHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val api: HeymoaAiApi,
    private val record: RecordMeetingAnalysisResponseHandler,
    private val reader: com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader,
) {
    operator fun invoke(requestId: String) {
        val body = requests.findById(requestId)?.requestBody ?: throw MeetingAnalysisRequestNotFoundException()
        val response = api.createMeetingAnalysis(body)
        record(requestId, reader.received(requestId, response).toReceipt())
    }
}
