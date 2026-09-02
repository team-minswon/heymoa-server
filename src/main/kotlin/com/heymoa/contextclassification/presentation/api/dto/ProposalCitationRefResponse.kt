package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonRawValue
import com.heymoa.contextclassification.application.dto.ProposalCitationRef
import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class ProposalCitationRefResponse(
    val segmentId: String,
    val sequence: Long,
    val role: ContextEvidenceRole,
    @get:JsonRawValue val metadata: String,
) {
    companion object {
        fun from(citation: ProposalCitationRef) =
            ProposalCitationRefResponse(citation.segmentId, citation.sequence, citation.role, citation.metadata)
    }
}
