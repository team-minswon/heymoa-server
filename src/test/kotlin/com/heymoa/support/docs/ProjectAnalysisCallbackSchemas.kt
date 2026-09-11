package com.heymoa.support.docs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.project.domain.ProjectAnalysisOutcome

/** 한 operation으로 합쳐진 descriptor를 실제 결과(성공·실패)의 합 타입으로 복원합니다. 목적은 개념 요약 하나입니다. */
internal object ProjectAnalysisCallbackSchemas {
    private val SUMMARY_RESULT = listOf("statements", "criteria", "unavailableReason")

    fun normalize(root: ObjectNode) {
        val schemas = root.path("components").path("schemas") as? ObjectNode ?: return
        val envelope = schemas.path("ProjectAnalysisCallbackRequest") as? ObjectNode ?: return
        val result = envelope.path("properties").path("result") as ObjectNode
        val union = envelope.objectNode().put("title", "ProjectAnalysisCallbackRequest")
        val alternatives = union.putArray("oneOf")
        for (outcome in ProjectAnalysisOutcome.entries.filter { it != ProjectAnalysisOutcome.PENDING }) {
            val variant = envelope.deepCopy()
            val name = "ProjectSummary" + when (outcome) {
                ProjectAnalysisOutcome.FAILED -> "FailedCallback"
                else -> "SucceededCallback"
            }
            variant.put("title", name)
            val properties = variant.path("properties") as ObjectNode
            (properties.path("outcome") as ObjectNode).putArray("enum").add(outcome.name)
            nullOnly(properties.path("noteId") as ObjectNode)
            nullOnly(properties.path("previousRunId") as ObjectNode)
            when (outcome) {
                ProjectAnalysisOutcome.FAILED -> {
                    nullOnly(properties.path("result") as ObjectNode)
                    nullOnly(properties.path("resultVersion") as ObjectNode)
                    (properties.path("error") as ObjectNode).put("nullable", false)
                }

                else -> {
                    val body = result.deepCopy().put("nullable", false)
                    (body.path("properties") as ObjectNode).retain(SUMMARY_RESULT)
                    body.putArray("required").apply { SUMMARY_RESULT.forEach(::add) }
                    properties.set<JsonNode>("result", body)
                    (properties.path("resultVersion") as ObjectNode).put("nullable", false)
                    nullOnly(properties.path("error") as ObjectNode)
                }
            }
            schemas.set<JsonNode>(name, variant)
            alternatives.addObject().put("${'$'}ref", "#/components/schemas/$name")
        }
        schemas.set<JsonNode>("ProjectAnalysisCallbackRequest", union)
    }

    private fun nullOnly(schema: ObjectNode) {
        val type = schema.path("type").asText()
        schema.removeAll()
        schema.put("type", type).put("nullable", true).putArray("enum").addNull()
    }
}
