package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.contextclassification.application.ContextApplyRejectReason
import com.heymoa.contextclassification.application.exception.ContextApplyInvalidException
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ProposalKey
import com.heymoa.contextclassification.domain.operation.ProposalDelta
import com.heymoa.contextclassification.domain.operation.ProposalOperations
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size

/** 연산마다 쓰는 필드가 다르다. 어느 필드가 있어야 하는지는 validator 가 연산의 규칙으로 본다. */
data class ProposalDeltaRequest(
    val operation: String,
    @field:Size(min = 13, max = 13) val targetProposalId: String? = null,
    @field:Min(1) val expectedTargetRevision: Long? = null,
    val resultKind: ContextCandidateKind? = null,
    val content: String? = null,
    @field:Valid val results: List<ProposalResultRequest> = emptyList(),
    @field:Valid val citations: List<ProposalCitationRequest> = emptyList(),
    val metadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
    val proposalMetadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {
    fun toDelta(): ProposalDelta = ProposalDelta(
        operation = ProposalOperations.byName(operation)
            ?: throw ContextApplyInvalidException(ContextApplyRejectReason.OPERATION_UNKNOWN),
        target = target(),
        kind = resultKind,
        content = content,
        results = results.map(ProposalResultRequest::toDraft),
        citations = citations.map(ProposalCitationRequest::toCitation),
        metadata = metadata.toString(),
        proposalMetadata = proposalMetadata.toString(),
    )

    private fun target(): ProposalKey? = when {
        targetProposalId == null && expectedTargetRevision == null -> null

        targetProposalId != null && expectedTargetRevision != null -> ProposalKey(
            targetProposalId,
            expectedTargetRevision,
        )

        else -> throw ContextApplyInvalidException(ContextApplyRejectReason.DELTA_FIELDS_INVALID)
    }
}
