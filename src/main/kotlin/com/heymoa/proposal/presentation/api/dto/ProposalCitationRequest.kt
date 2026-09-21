package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.operation.Citation
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

data class ProposalCitationRequest(
    val segmentId: String,
    val role: CitationRole,
    val metadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {

    fun toCitation(): Citation = Citation(segmentId, role, metadata.toString())
}
