package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.contextclassification.application.dto.ContextCandidateDelivery
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryChange
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateSemanticKey

class ContextOperationOutboxDecoder(private val json: StrictOutboxJsonReader) {
    private val snapshots = ContextOperationSnapshotValidator(json)

    fun decode(row: ContextOutboxRow, root: JsonNode): ContextCandidateDelivery {
        if (row.type != OPERATION_TYPE || row.eventVersion != 2) json.fail("지원하지 않는 operation outbox입니다")
        json.exact(root, OPERATION_FIELDS)
        val operationEvent = json.required(root, "operationEvent")
        json.exact(operationEvent, OPERATION_EVENT_FIELDS)
        val scope = OutboxScope(
            json.tsid(root, "workspaceId"),
            json.tsid(root, "projectId"),
            json.tsid(root, "noteId"),
            json.runKey(operationEvent, "runKey"),
        )
        val outputOrdinal = json.int(operationEvent, "outputOrdinal")
        val eventId = json.tsid(root, "outboxEventId")
        val appliedAt = json.instant(root, "appliedAt")
        if (outputOrdinal !in 0..6 || eventId != row.id || scope.noteId != row.noteId ||
            scope.runKey != row.runKey || outputOrdinal != row.outputOrdinal || appliedAt != row.occurredAt
        ) {
            json.fail("operation outbox identity가 일치하지 않습니다")
        }
        val operation = json.enum<ContextCandidateOperation>(root, "operation")
        val to = snapshots.revision(json.required(root, "toRevision"), scope, scope.runKey)
        val from = json.nullable(root, "fromRevision").takeUnless { it.isNull }
            ?.let { snapshots.revision(it, scope, null) }
        snapshots.validateTransition(operation, from, to)
        val changes = if (operation == ContextCandidateOperation.RESOLVE) {
            resolutionChanges(root, scope, from!!, to)
        } else {
            ordinaryChanges(root, operation, from, to)
        }
        return ContextCandidateDelivery(row.id, row.noteId, row.occurredAt, changes)
    }

    private fun ordinaryChanges(
        root: JsonNode,
        operation: ContextCandidateOperation,
        from: OutboxRevision?,
        to: OutboxRevision,
    ): List<ContextCandidateDeliveryChange> {
        if (!json.nullable(root, "resolution").isNull) json.fail("일반 operation에 resolution이 있습니다")
        val evidence = snapshots.evidence(json.required(root, "evidenceLinks"), to)
        snapshots.anchors(json.required(root, "contextAnchorLinks"), to)
        snapshots.validateEvidence(operation, from, to, evidence)
        return listOf(to.change(operation, 0, to.resolvesCandidateId, evidence))
    }

    private fun resolutionChanges(
        root: JsonNode,
        scope: OutboxScope,
        from: OutboxRevision,
        to: OutboxRevision,
    ): List<ContextCandidateDeliveryChange> {
        val rootEvidence = json.required(root, "evidenceLinks")
        val rootAnchors = json.required(root, "contextAnchorLinks")
        if (!rootEvidence.isArray || !rootAnchors.isArray || !rootEvidence.isEmpty || !rootAnchors.isEmpty) {
            json.fail("RESOLVE root provenance가 비어 있지 않습니다")
        }
        val resolution = json.required(root, "resolution")
        json.exact(resolution, RESOLUTION_FIELDS)
        json.tsid(resolution, "resolutionId")
        val question = snapshots.revision(json.required(resolution, "question"), scope, scope.runKey)
        if (question != to) json.fail("RESOLVE question snapshot이 일치하지 않습니다")
        val resultNodes = json.required(resolution, "results")
        if (!resultNodes.isArray || resultNodes.size() !in 1..3) json.fail("RESOLVE result 개수가 올바르지 않습니다")
        val results = resultNodes.map { result(it, scope, to.candidateId) }
        if (results.map(OutboxResult::ordinal) != results.indices.toList()) {
            json.fail("RESOLVE resultOrdinal이 연속적이지 않습니다")
        }
        if (results.map { it.revision.candidateId to it.revision.revision }.toSet().size != results.size) {
            json.fail("RESOLVE result identity가 중복됩니다")
        }
        val semanticKeys = results.map {
            ContextCandidateSemanticKey.of(it.revision.kind, it.revision.content)
        }
        if (ContextCandidateSemanticKey.hasDuplicate(semanticKeys)) json.fail("RESOLVE result 의미가 중복됩니다")
        snapshots.validateResolve(from, to, results)
        return listOf(to.change(ContextCandidateOperation.RESOLVE, 0, null, emptyList())) + results.map { result ->
            result.revision.change(
                ContextCandidateOperation.RESOLVE,
                result.ordinal + 1,
                to.candidateId,
                result.evidence,
            )
        }
    }

    private fun result(node: JsonNode, scope: OutboxScope, questionId: String): OutboxResult {
        json.exact(node, RESULT_FIELDS)
        val ordinal = json.int(node, "resultOrdinal")
        if (ordinal !in 0..2) json.fail("RESOLVE resultOrdinal 범위가 올바르지 않습니다")
        val revision = snapshots.revision(json.required(node, "revision"), scope, scope.runKey)
        if (revision.candidateId == questionId) json.fail("RESOLVE result candidate가 question과 같습니다")
        val evidence = snapshots.evidence(json.required(node, "evidenceLinks"), revision)
        snapshots.anchors(json.required(node, "contextAnchorLinks"), revision)
        snapshots.validateEvidence(ContextCandidateOperation.CREATE, null, revision, evidence)
        return OutboxResult(ordinal, revision, evidence)
    }

    private companion object {
        const val OPERATION_TYPE = "CONTEXT_CANDIDATE_OPERATION_COMMITTED"
        val OPERATION_FIELDS = setOf(
            "outboxEventId", "operationEvent", "workspaceId", "projectId", "noteId", "operation",
            "fromRevision", "toRevision", "resolution", "evidenceLinks", "contextAnchorLinks", "appliedAt",
        )
        val OPERATION_EVENT_FIELDS = setOf("runKey", "outputOrdinal")
        val RESOLUTION_FIELDS = setOf("resolutionId", "question", "results")
        val RESULT_FIELDS = setOf("resultOrdinal", "revision", "evidenceLinks", "contextAnchorLinks")
    }
}
