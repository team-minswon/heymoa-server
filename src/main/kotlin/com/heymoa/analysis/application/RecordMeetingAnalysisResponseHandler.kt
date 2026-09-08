package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class RecordMeetingAnalysisResponseHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val mapper: ObjectMapper,
    private val validator: MeetingAnalysisResultValidator,
) {
    @Transactional
    operator fun invoke(requestId: String, response: JsonNode) {
        val request = requests.findByIdForUpdate(requestId) ?: throw AnalysisJobNotFoundException()
        validator.validate(mapper.readTree(request.requestBody), response, terminal = false)
        request.bindExecution(response["runId"].textValue(), response["inputVersion"].textValue())
        // 200 TERMINAL도 callback 본문 저장을 대신하지 않습니다.
    }
}
