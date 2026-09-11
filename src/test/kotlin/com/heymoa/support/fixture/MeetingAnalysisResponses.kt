package com.heymoa.support.fixture

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

fun meetingAnalysisResponse(mapper: ObjectMapper, requestBody: String, terminal: Boolean): ObjectNode {
    val request = mapper.readTree(requestBody)
    return mapper.createObjectNode().apply {
        put("requestId", request["requestId"].textValue())
        put("noteId", request["inputs"]["noteId"].textValue())
        put("projectId", request["inputs"]["projectId"].textValue())
        put("runId", TestTsid.of("ai-run"))
        put("inputVersion", "input-version")
        putNull("previousRunId")
        put("status", if (terminal) "TERMINAL" else "ACCEPTED")
        set<JsonNode>("requestedRegions", request["requestedRegions"])
        putArray("retainedResults")
        val regions = putArray("regions")
        request["requestedRegions"].forEach { region ->
            regions.addObject().apply {
                put("region", region.textValue())
                put("status", if (terminal) "FAILED" else "PENDING")
                if (terminal) putObject("error").put("code", "SOURCE_BINDING_UNAVAILABLE").put("message", "출처 부재")
            }
        }
    }
}
