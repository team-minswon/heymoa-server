package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalOperations
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size

/** 연산마다 쓰는 필드가 다르다. 어느 필드가 있어야 하는지는 validator 가 연산의 규칙으로 본다. */
data class ProposalDeltaRequest(
    val operation: String,
    @field:Size(min = 13, max = 13) val targetProposalId: String? = null,
    @field:Min(1) val expectedTargetRevision: Long? = null,
    val resultKind: ProposalKind? = null,
    val content: String? = null,
    @field:Valid val results: List<ProposalResultRequest> = emptyList(),
    @field:Valid val citations: List<ProposalCitationRequest> = emptyList(),
    val metadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
    val proposalMetadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {
    fun toDelta(): ProposalDelta = ProposalDelta(
        operation = ProposalOperations.byName(operation)
            ?: throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.OPERATION_UNKNOWN),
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

        else -> throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.DELTA_FIELDS_INVALID)
    }
}
