package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.REF
import com.heymoa.support.docs.OpenApiSchemaBuilders.arrayOfRef
import com.heymoa.support.docs.OpenApiSchemaBuilders.boundedCountSchema
import com.heymoa.support.docs.OpenApiSchemaBuilders.integerSchema
import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import com.heymoa.support.docs.OpenApiSchemaBuilders.refSchema
import com.heymoa.support.docs.OpenApiSchemaBuilders.stringEnum
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.dataformat.yaml.YAMLFactory

internal object ProposalSchemaNormalizer {
    private val yamlMapper = ObjectMapper(YAMLFactory())
    private val contextSnapshotKey =
        OperationKey("/internal/v1/notes/{noteId}/transcript-analysis-snapshot", "get")

    fun normalize(root: ObjectNode) {
        normalizeContextSnapshotQuery(root)
        val stream = checkNotNull(
            ProposalSchemaNormalizer::class.java.getResourceAsStream("/openapi/proposal-schemas.yml"),
        )
        val source = stream.bufferedReader().use { it.readText() }.replace("__REF__", REF)
        val contractSchemas = yamlMapper.readTree(source) as ObjectNode
        val schemas = root.objectNode("components").objectNode("schemas")
        contractSchemas.properties().forEach { (name, schema) -> schemas.set(name, schema) }
        normalizeContextSnapshotResponse(schemas.path("TranscriptAnalysisSnapshotResponse"))
        normalizeTranscriptAnalysisRunResponse(schemas.path("TranscriptAnalysisRunResponse"))
        normalizeTranscriptAnalysisSnapshotResponse(schemas.path("ProposalsResponse"))
        normalizeProposalRevisionHistoryResponse(schemas.path("ProposalRevisionHistoryResponse"))
    }

    private fun normalizeContextSnapshotQuery(root: ObjectNode) {
        val operation = root.path("paths").path(contextSnapshotKey.path).path(contextSnapshotKey.method)
        val parameters = operation.path("parameters") as? ArrayNode ?: return
        mapOf("afterSequence" to 0, "toSequence" to 1, "contextFromSequence" to 1).forEach { (name, minimum) ->
            val parameter = parameters.filterIsInstance<ObjectNode>()
                .firstOrNull { it.path("name").asString() == name && it.path("in").asString() == "query" }
                ?: return@forEach
            parameter.set("schema", integerSchema("int64").put("minimum", minimum))
        }
    }

    private fun normalizeContextSnapshotResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        val language = data.path("properties").get("language")
        val properties = jsonMapper.createObjectNode()
        data.set("properties", properties)
        data.put("additionalProperties", false)
        data.putArray("required").also { required ->
            listOf("noteId", "meetingEnded", "maxSequence", "boundarySequence", "batch", "beforeSequence", "proposals")
                .forEach(required::add)
        }
        properties.set("noteId", refSchema("Tsid"))
        language?.let { properties.set("language", it) }
        properties.set("batch", refSchema("SnapshotBatch"))
        properties.set("beforeSequence", arrayOfRef("SnapshotSegment"))
        properties.set("proposals", arrayOfRef("ProposalHead"))
        properties.set("maxSequence", integerSchema("int64").put("minimum", 0))
        properties.set("meetingEnded", jsonMapper.createObjectNode().put("type", "boolean"))
        properties.set(
            "boundarySequence",
            integerSchema("int64").put("minimum", 0).put("nullable", true),
        )
    }

    private fun normalizeTranscriptAnalysisRunResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        val properties = jsonMapper.createObjectNode()
        data.set("properties", properties)
        data.put("additionalProperties", false)
        data.putArray("required").also { required ->
            listOf(
                "runId",
                "status",
                "rejectionReason",
                "appliedOperationCount",
                "appliedSemanticUnitCount",
                "appliedAt",
            )
                .forEach(required::add)
        }
        properties.set("runId", refSchema("RunId"))
        properties.set(
            "status",
            stringEnum("IN_PROGRESS", "APPLIED", "PARTIAL_RECORDED", "REJECTED_OUTPUT", "REJECTED_INVALID"),
        )
        properties.set(
            "rejectionReason",
            jsonMapper.createObjectNode().put("type", "string").put("nullable", true)
                .put("description", "거절 사유 식별자. 값 집합은 서버가 정하고 계약이 아니다"),
        )
        properties.set("appliedOperationCount", boundedCountSchema())
        properties.set("appliedSemanticUnitCount", boundedCountSchema())
        properties.set("appliedAt", refSchema("UtcMillisTimestamp").put("nullable", true))
    }

    private fun normalizeTranscriptAnalysisSnapshotResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        data.put("additionalProperties", false)
        data.putArray("required").add("proposals").add("runs")
        data.putObject("properties").apply {
            set(
                "proposals",
                arrayOfRef("ProposalRevision")
                    .put("description", "(createdSequence, proposalId) 오름차순. OPEN/CLOSED 를 모두 포함한다."),
            )
            set(
                "runs",
                arrayOfRef("TranscriptAnalysisRunRange")
                    .put("description", "(fromSequence, toSequence, runId) 오름차순. 적용된 run 전체다."),
            )
        }
    }

    private fun normalizeProposalRevisionHistoryResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        data.put("additionalProperties", false)
        data.putArray("required").add("proposalId").add("revisions")
        data.putObject("properties").apply {
            set("proposalId", refSchema("Tsid"))
            set("revisions", arrayOfRef("ProposalRevision").put("description", "판 오름차순"))
        }
    }
}
