package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.contextclassification.application.dto.ContextCandidateDelivery
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryChange
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation

/**
 * operation outbox 행을 전달 모양으로 읽는다. 전이·근거 개수·의미 중복 같은 불변식은 apply 가
 * 이미 지켰으므로 여기서 되풀이하지 않는다 — 되풀이하면 쓴 쪽과 읽는 쪽이 같은 기준이어야 한다는
 * 결합만 생기고, 어긋나면 영구 격리가 났다 (APP-543).
 */
class ContextOperationOutboxDecoder(private val json: StrictOutboxJsonReader) {
    fun decode(row: ContextOutboxRow, root: JsonNode): ContextCandidateDelivery {
        if (row.type != OPERATION_TYPE) json.fail("지원하지 않는 operation outbox입니다")
        val operation = json.enum<ContextCandidateOperation>(root, "operation")
        val to = revision(json.required(root, "toRevision"))
        val changes = if (operation == ContextCandidateOperation.RESOLVE) {
            resolutionChanges(root, to)
        } else {
            listOf(to.change(operation, 0, to.resolvesCandidateId, evidence(root)))
        }
        return ContextCandidateDelivery(row.id, row.noteId, row.occurredAt, changes)
    }

    private fun resolutionChanges(root: JsonNode, question: OutboxRevision): List<ContextCandidateDeliveryChange> {
        val resolution = json.required(root, "resolution")
        val results = json.array(resolution, "results")
            .sortedBy { json.int(it, "resultOrdinal") }
            .map { revision(json.required(it, "revision")) to evidence(it) }
        return listOf(question.change(ContextCandidateOperation.RESOLVE, 0, null, emptyList())) +
            results.mapIndexed { index, (revision, evidence) ->
                revision.change(ContextCandidateOperation.RESOLVE, index + 1, question.candidateId, evidence)
            }
    }

    private fun revision(node: JsonNode) = OutboxRevision(
        json.text(node, "candidateId"),
        json.long(node, "revision"),
        json.enum(node, "kind"),
        json.enum(node, "status"),
        json.optionalEnum(node, "closeReason"),
        json.text(node, "content"),
        json.long(node, "createdSequence"),
        json.long(node, "lastEvidenceSequence"),
        json.int(node, "aiSemanticRevisionCount"),
        json.optionalText(node, "resolvesCandidateId"),
    )

    private fun evidence(node: JsonNode): List<ContextCandidateDeliveryEvidence> = json.array(node, "evidenceLinks")
        .map { link ->
            ContextCandidateDeliveryEvidence(
                json.text(link, "segmentId"),
                json.long(link, "sequence"),
                json.enum(link, "role"),
            )
        }

    private companion object {
        const val OPERATION_TYPE = "CONTEXT_CANDIDATE_OPERATION_COMMITTED"
    }
}
