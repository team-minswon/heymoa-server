package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.arrayOfRef
import com.heymoa.support.docs.OpenApiSchemaBuilders.integerSchema
import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import com.heymoa.support.docs.OpenApiSchemaBuilders.refSchema
import com.heymoa.support.docs.OpenApiSchemaBuilders.stringEnum
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

internal object AnalysisCandidateLedgerSchemas {
    fun normalize(root: ObjectNode) {
        val schemas = root.objectNode("components").objectNode("schemas")
        schemas.set("AnalysisCandidateEvidenceLink", analysisCandidateEvidenceLinkSchema())
        schemas.set("AnalysisCandidateLedgerEntry", analysisCandidateLedgerEntrySchema())
        schemas.set("AnalysisCandidateLedger", analysisCandidateLedgerSchema())

        val contextData = schemas.path("InternalNoteContextResponse").path("properties").path("data") as? ObjectNode
        val contextProperties = contextData?.path("properties") as? ObjectNode
        contextProperties?.set("candidateLedger", refSchema("AnalysisCandidateLedger"))
        (contextData?.path("required") as? ArrayNode)?.let { required ->
            val kept = required.filterNot { it.asString() == "candidateLedger" }
            required.removeAll()
            kept.forEach(required::add)
        }
    }

    private fun analysisCandidateLedgerSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisCandidateLedger")
        put("type", "object")
        put("additionalProperties", false)
        putArray("required").add("snapshotKey").add("candidates")
        putObject("properties").apply {
            set("snapshotKey", refSchema("Sha256"))
            set("candidates", arrayOfRef("AnalysisCandidateLedgerEntry"))
        }
    }

    private fun analysisCandidateLedgerEntrySchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisCandidateLedgerEntry")
        put("type", "object")
        put("additionalProperties", false)
        putArray("required").apply {
            listOf(
                "candidateId",
                "revision",
                "kind",
                "status",
                "closeReason",
                "content",
                "evidenceLinks",
                "createdSequence",
                "lastEvidenceSequence",
                "aiSemanticRevisionCount",
            ).forEach(::add)
        }
        putObject("properties").apply {
            set("candidateId", refSchema("Tsid"))
            set("revision", integerSchema("int64").put("minimum", 1))
            set(
                "kind",
                stringEnum("AGENDA", "DECISION", "ACTION_ITEM", "ISSUE", "QUESTION", "STATUS_REPORT", "INSIGHT"),
            )
            set("status", stringEnum("OPEN", "CLOSED"))
            set(
                "closeReason",
                stringEnum("RETRACTED", "RESOLVED").put("nullable", true).apply { withArray("enum").addNull() },
            )
            set("content", jsonMapper.createObjectNode().put("type", "string").put("maxLength", 500))
            set("evidenceLinks", arrayOfRef("AnalysisCandidateEvidenceLink"))
            set("createdSequence", integerSchema("int64").put("minimum", 1).put("nullable", true))
            set("lastEvidenceSequence", integerSchema("int64").put("minimum", 1).put("nullable", true))
            set("aiSemanticRevisionCount", integerSchema("int32").put("minimum", 0).put("nullable", true))
        }
        putArray("oneOf").apply {
            addObject().apply {
                put("title", "OpenCandidate")
                putArray("required").add("status").add("closeReason")
                putObject("properties").apply {
                    putObject("status").put("type", "string").putArray("enum").add("OPEN")
                    putObject("closeReason").put("nullable", true).putArray("enum").addNull()
                }
            }
            addObject().apply {
                put("title", "RetractedCandidate")
                putArray("required").add("status").add("closeReason")
                putObject("properties").apply {
                    putObject("status").put("type", "string").putArray("enum").add("CLOSED")
                    putObject("closeReason").put("type", "string").putArray("enum").add("RETRACTED")
                }
            }
            addObject().apply {
                put("title", "ResolvedQuestion")
                putArray("required").add("kind").add("status").add("closeReason")
                putObject("properties").apply {
                    putObject("kind").put("type", "string").putArray("enum").add("QUESTION")
                    putObject("status").put("type", "string").putArray("enum").add("CLOSED")
                    putObject("closeReason").put("type", "string").putArray("enum").add("RESOLVED")
                }
            }
        }
    }

    private fun analysisCandidateEvidenceLinkSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisCandidateEvidenceLink")
        put("type", "object")
        put("additionalProperties", false)
        putArray("required").add("segmentId").add("sequence").add("role")
        putObject("properties").apply {
            set("segmentId", refSchema("Tsid"))
            set("sequence", integerSchema("int64").put("minimum", 1))
            set("role", stringEnum("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES"))
        }
    }
}
