package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.operation.Citation

data class ProposalCitationRequest(
    val segmentId: String,
    val role: CitationRole,
    val metadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {

    fun toCitation(): Citation = Citation(segmentId, role, metadata.toString())
}
