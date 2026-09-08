package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReceiveMeetingAnalysisCallbackService(
    private val requests: MeetingAnalysisRequestRepository,
    private val mapper: ObjectMapper,
    private val validator: MeetingAnalysisResultValidator,
) {
    @Transactional
    operator fun invoke(requestId: String, callback: JsonNode) {
        val request = requests.findByIdForUpdate(requestId) ?: throw AnalysisJobNotFoundException()
        validator.validate(mapper.readTree(request.requestBody), callback, terminal = true)
        request.bindExecution(callback["runId"].textValue(), callback["inputVersion"].textValue())
        request.callbackBody?.let {
            if (mapper.readTree(it) != callback) throw MeetingAnalysisRequestConflictException()
            return
        }
        request.storeCallback(mapper.writeValueAsString(callback))
    }
}
