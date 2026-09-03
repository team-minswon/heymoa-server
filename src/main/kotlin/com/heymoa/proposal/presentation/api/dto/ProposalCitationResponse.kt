package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.ProposalCitationProjection
import com.heymoa.proposal.domain.CitationRole

data class ProposalCitationResponse(
    val segmentId: String,
    val sequence: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val text: String,
    val role: CitationRole,
) {
    companion object {
        fun from(projection: ProposalCitationProjection) = ProposalCitationResponse(
            segmentId = projection.segmentId,
            sequence = projection.sequence,
            startedAtMs = projection.startedAtMs,
            endedAtMs = projection.endedAtMs,
            text = projection.text,
            role = projection.role,
        )
    }
}
