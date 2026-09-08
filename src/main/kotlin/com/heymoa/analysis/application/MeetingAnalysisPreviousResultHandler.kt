package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisPreviousResultHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val mapper: ObjectMapper,
) {
    fun callback(request: JsonNode): JsonNode? {
        val run = request.path("previousRunId")
        if (run.isNull || run.isMissingNode) return null
        val previous = requests.findByRunId(run.textValue()) ?: throw MeetingAnalysisRequestConflictException()
        val body = previous.callbackBody ?: throw MeetingAnalysisRequestConflictException()
        return mapper.readTree(body)
    }

    fun retained(previous: JsonNode?, requested: List<String>): JsonNode {
        val retained = mapper.createArrayNode()
        for (region in listOf("RELATIONS", "EVALUATION").filterNot { it in requested }) {
            if (previous == null) throw MeetingAnalysisRequestConflictException()
            val success = previous.path("regions").singleOrNull {
                it.path("region").textValue() == region && it.path("status").textValue() == "SUCCEEDED"
            }
            if (success != null) {
                retained.addObject().apply {
                    put("region", region)
                    set<JsonNode>("runId", previous["runId"])
                    set<JsonNode>("resultVersion", success["resultVersion"])
                }
            } else {
                val original = previous.path("retainedResults").singleOrNull {
                    it.path("region").textValue() == region
                } ?: throw MeetingAnalysisRequestConflictException()
                retained.add(original)
            }
        }
        return retained
    }
}
