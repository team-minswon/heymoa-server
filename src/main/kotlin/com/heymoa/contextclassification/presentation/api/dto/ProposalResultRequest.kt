package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.operation.ProposalDraft
import jakarta.validation.Valid

data class ProposalResultRequest(
    val resultKind: ContextCandidateKind,
    val content: String,
    @field:Valid val citations: List<ProposalCitationRequest>,
    val proposalMetadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {
    fun toDraft(): ProposalDraft = ProposalDraft(
        resultKind,
        content,
        citations.map(ProposalCitationRequest::toCitation),
        proposalMetadata.toString(),
    )
}
