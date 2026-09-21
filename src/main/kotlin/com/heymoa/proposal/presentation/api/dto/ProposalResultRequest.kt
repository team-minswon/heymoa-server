package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.operation.ProposalDraft
import jakarta.validation.Valid
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

data class ProposalResultRequest(
    val resultKind: ProposalKind,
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
