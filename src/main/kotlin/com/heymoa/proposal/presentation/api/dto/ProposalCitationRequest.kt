package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.operation.Citation
import jakarta.validation.constraints.Size

data class ProposalCitationRequest(
    @field:Size(min = 13, max = 13) val segmentId: String,
    val role: CitationRole,
    val metadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {
    fun toCitation(): Citation = Citation(segmentId, role, metadata.toString())
}
