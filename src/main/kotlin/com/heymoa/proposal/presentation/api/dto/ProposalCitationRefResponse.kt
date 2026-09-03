package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonRawValue
import com.heymoa.proposal.application.dto.ProposalCitationRef
import com.heymoa.proposal.domain.CitationRole

data class ProposalCitationRefResponse(
    val segmentId: String,
    val sequence: Long,
    val role: CitationRole,
    @get:JsonRawValue val metadata: String,
) {
    companion object {
        fun from(citation: ProposalCitationRef) =
            ProposalCitationRefResponse(citation.segmentId, citation.sequence, citation.role, citation.metadata)
    }
}
