package com.heymoa.support.fixture

import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode

fun meetingAnalysisResponse(mapper: ObjectMapper, requestBody: String, terminal: Boolean): ObjectNode {
    val request = mapper.readTree(requestBody)
    return mapper.createObjectNode().apply {
        put("requestId", request["requestId"].stringValue())
        put("noteId", request["inputs"]["noteId"].stringValue())
        put("projectId", request["inputs"]["projectId"].stringValue())
        put("runId", TestTsid.of("ai-run"))
        put("inputVersion", "input-version")
        put("status", if (terminal) "TERMINAL" else "ACCEPTED")
        set("requestedRegions", request["requestedRegions"])
        val regions = putArray("regions")
        request["requestedRegions"].forEach { region ->
            regions.addObject().apply {
                put("region", region.stringValue())
                put("status", if (terminal) "FAILED" else "PENDING")
                if (terminal) putObject("error").put("code", "SOURCE_BINDING_UNAVAILABLE").put("message", "출처 부재")
            }
        }
    }
}
