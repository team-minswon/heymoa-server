@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.support.fixture.TestTsid
import java.time.Instant

internal const val EVENT_ID = "0HZX2K7M9Q4AB"
private const val NOTE_ID = "0HZX2K7M9Q4AD"
private const val RUN_ID = "0HZX2K7M9Q4AE"

internal fun strictMapper(): ObjectMapper = jacksonObjectMapper().findAndRegisterModules()

internal fun operationRow(payload: String, occurredAt: Instant) = ContextOutboxRow(
    ContextOutboxSource.OPERATION,
    EVENT_ID,
    NOTE_ID,
    RUN_ID,
    "0J00000000RN1",
    0,
    "CONTEXT_CANDIDATE_OPERATION_COMMITTED",
    2,
    payload,
    occurredAt,
)

internal fun batchRow(payload: String, occurredAt: Instant) = ContextOutboxRow(
    ContextOutboxSource.BATCH,
    EVENT_ID,
    NOTE_ID,
    RUN_ID,
    "0J00000000RN1",
    null,
    "CONTEXT_CLASSIFICATION_BATCH_APPLIED",
    1,
    payload,
    occurredAt,
)

internal fun operationPayload() =
    """{"outboxEventId":"$EVENT_ID","operationEvent":{"runKey":"0J00000000RN1","outputOrdinal":0},"workspaceId":"0HZX2K7M9Q4AF","projectId":"0HZX2K7M9Q4AG","noteId":"$NOTE_ID","operation":"CREATE","fromRevision":null,"toRevision":{"candidateId":"0HZX2K7M9Q4AH","revision":1,"kind":"DECISION","status":"OPEN","closeReason":null,"content":"결정","origin":"AI_CLASSIFIER","actorType":"AI","actorId":null,"sourceRunKey":"0J00000000RN1","workspaceId":"0HZX2K7M9Q4AF","projectId":"0HZX2K7M9Q4AG","noteId":"$NOTE_ID","createdSequence":1,"lastEvidenceSequence":1,"aiSemanticRevisionCount":0,"revisionSource":"LIVE","resolvesCandidateId":null,"createdAt":"2026-08-25T00:00:00Z"},"resolution":null,"evidenceLinks":[{"evidenceLinkId":"0HZX2K7M9Q4AJ","candidateId":"0HZX2K7M9Q4AH","candidateRevision":1,"segmentId":"0HZX2K7M9Q4AK","sequence":1,"role":"SUPPORTS","source":"BATCH","line":1,"startOffset":0,"endOffset":2,"renderedTextHash":"${"a".repeat(
        64,
    )}"}],"contextAnchorLinks":[],"appliedAt":"2026-08-25T00:00:00Z"}"""

internal fun operationPayloadEvidence() =
    """{"evidenceLinkId":"0HZX2K7M9Q4AJ","candidateId":"0HZX2K7M9Q4AH","candidateRevision":1,"segmentId":"0HZX2K7M9Q4AK","sequence":1,"role":"SUPPORTS","source":"BATCH","line":1,"startOffset":0,"endOffset":2,"renderedTextHash":"${"a".repeat(
        64,
    )}"}"""

internal fun revisionOperationPayload(mapper: ObjectMapper, operation: String): ObjectNode {
    val root = mapper.readTree(operationPayload()) as ObjectNode
    root.put("operation", operation)
    val toRevision = root.get("toRevision") as ObjectNode
    val fromRevision = toRevision.deepCopy()
    fromRevision.put("sourceRunKey", TestTsid.of("previous-run"))
    root.replace("fromRevision", fromRevision)
    toRevision.put("revision", 2)
    toRevision.put("aiSemanticRevisionCount", 1)
    if (operation == "AMEND" || operation == "CORRECT") {
        toRevision.put("content", "수정된 결정")
    }
    if (operation == "RETRACT") {
        toRevision.put("status", "CLOSED")
        toRevision.put("closeReason", "RETRACTED")
        evidence(root).put("role", "RETRACTS")
    }
    if (operation == "CORRECT") {
        val refutes = evidence(root).deepCopy()
        refutes.put("evidenceLinkId", "0HZX2K7M9Q4AQ")
        refutes.put("role", "REFUTES")
        (root.get("evidenceLinks") as com.fasterxml.jackson.databind.node.ArrayNode).add(refutes)
    }
    root.get("evidenceLinks").forEach { (it as ObjectNode).put("candidateRevision", 2) }
    return root
}

internal fun resolvePayload(mapper: ObjectMapper): ObjectNode {
    val root = revisionOperationPayload(mapper, "RESOLVE")
    val question = root.get("toRevision") as ObjectNode
    question.put("kind", "QUESTION")
    question.put("status", "CLOSED")
    question.put("closeReason", "RESOLVED")
    (root.get("fromRevision") as ObjectNode).put("kind", "QUESTION")
    root.replace("evidenceLinks", mapper.createArrayNode())
    val resultRevision = question.deepCopy()
    resultRevision.put("candidateId", "0HZX2K7M9Q4AM")
    resultRevision.put("revision", 1)
    resultRevision.put("kind", "DECISION")
    resultRevision.put("status", "OPEN")
    resultRevision.putNull("closeReason")
    resultRevision.put("aiSemanticRevisionCount", 0)
    resultRevision.put("resolvesCandidateId", "0HZX2K7M9Q4AH")
    val result = mapper.createObjectNode()
    result.put("resultOrdinal", 0)
    result.replace("revision", resultRevision)
    val resultEvidence = mapper.readTree(operationPayloadEvidence()) as ObjectNode
    resultEvidence.put("evidenceLinkId", "0HZX2K7M9Q4AP")
    resultEvidence.put("candidateId", "0HZX2K7M9Q4AM")
    resultEvidence.put("candidateRevision", 1)
    result.replace("evidenceLinks", mapper.createArrayNode().add(resultEvidence))
    result.replace("contextAnchorLinks", mapper.createArrayNode())
    val resolution = mapper.createObjectNode()
    resolution.put("resolutionId", "0HZX2K7M9Q4AN")
    resolution.replace("question", question.deepCopy())
    resolution.replace("results", mapper.createArrayNode().add(result))
    root.replace("resolution", resolution)
    return root
}

internal fun evidence(root: ObjectNode) = root.get("evidenceLinks").first() as ObjectNode

internal fun resultRevision(root: ObjectNode) =
    root.get("resolution").get("results").first().get("revision") as ObjectNode

internal fun batchPayload() =
    """{"outboxEventId":"$EVENT_ID","runKey":"0J00000000RN1","noteId":"$NOTE_ID","applyStatus":"APPLIED","fromSequence":1,"toSequence":2,"fromStartedAtMs":0,"toEndedAtMs":200,"rawDeltaSaturated":false,"semanticUnitSaturated":false,"appliedAt":"2026-08-25T00:00:00Z"}"""
