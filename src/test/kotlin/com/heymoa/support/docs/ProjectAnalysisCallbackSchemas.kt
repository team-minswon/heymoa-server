package com.heymoa.support.docs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.presentation.api.dto.ProjectAnalysisCallbackOutcome

/** 한 operation으로 합쳐진 descriptor를 실제 목적·결과의 합 타입으로 복원합니다. */
internal object ProjectAnalysisCallbackSchemas {
    fun normalize(root: ObjectNode) {
        val schemas = root.path("components").path("schemas") as? ObjectNode ?: return
        val envelope = schemas.path("ProjectAnalysisCallbackRequest") as? ObjectNode ?: return
        val result = envelope.path("properties").path("result") as ObjectNode
        val union = envelope.objectNode().put("title", "ProjectAnalysisCallbackRequest")
        val alternatives = union.putArray("oneOf")
        for (purpose in ProjectAnalysisPurpose.entries) {
            for (outcome in ProjectAnalysisCallbackOutcome.entries) {
                val variant = envelope.deepCopy()
                val name = "Project" + when (purpose) {
                    ProjectAnalysisPurpose.COMPARISON -> "Comparison"
                    ProjectAnalysisPurpose.CONCEPT_SUMMARY -> "Summary"
                } + when (outcome) {
                    ProjectAnalysisCallbackOutcome.SUCCEEDED -> "SucceededCallback"
                    ProjectAnalysisCallbackOutcome.FAILED -> "FailedCallback"
                }
                variant.put("title", name)
                val properties = variant.path("properties") as ObjectNode
                (properties.path("purpose") as ObjectNode).putArray("enum").add(purpose.name)
                (properties.path("outcome") as ObjectNode).putArray("enum").add(outcome.name)
                if (purpose == ProjectAnalysisPurpose.CONCEPT_SUMMARY) {
                    nullOnly(properties.path("noteId") as ObjectNode)
                } else {
                    (properties.path("noteId") as ObjectNode).put("nullable", false)
                }
                nullOnly(properties.path("previousRunId") as ObjectNode)
                when (outcome) {
                    ProjectAnalysisCallbackOutcome.FAILED -> {
                        nullOnly(properties.path("result") as ObjectNode)
                        nullOnly(properties.path("resultVersion") as ObjectNode)
                        (properties.path("error") as ObjectNode).put("nullable", false)
                    }

                    ProjectAnalysisCallbackOutcome.SUCCEEDED -> {
                        val names = when (purpose) {
                            ProjectAnalysisPurpose.COMPARISON -> listOf(
                                "relations",
                                "updates",
                                "additions",
                                "limitations",
                                "unresolved",
                            )

                            ProjectAnalysisPurpose.CONCEPT_SUMMARY -> listOf(
                                "statements",
                                "criteria",
                                "unavailableReason",
                            )
                        }
                        val body = result.deepCopy().put("nullable", false)
                        (body.path("properties") as ObjectNode).retain(names)
                        body.putArray("required").apply { names.forEach(::add) }
                        properties.set<JsonNode>("result", body)
                        (properties.path("resultVersion") as ObjectNode).put("nullable", false)
                        nullOnly(properties.path("error") as ObjectNode)
                    }
                }
                schemas.set<JsonNode>(name, variant)
                alternatives.addObject().put("${'$'}ref", "#/components/schemas/$name")
            }
        }
        schemas.set<JsonNode>("ProjectAnalysisCallbackRequest", union)
    }

    private fun nullOnly(schema: ObjectNode) {
        val type = schema.path("type").asText()
        schema.removeAll()
        schema.put("type", type).put("nullable", true).putArray("enum").addNull()
    }
}
