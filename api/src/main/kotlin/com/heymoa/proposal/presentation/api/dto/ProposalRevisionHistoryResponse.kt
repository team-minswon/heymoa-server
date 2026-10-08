package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.ProposalRevisionHistoryProjection

data class ProposalRevisionHistoryResponse(val proposalId: String, val revisions: List<ProposalRevisionResponse>) {
    companion object {
        fun from(projection: ProposalRevisionHistoryProjection) = ProposalRevisionHistoryResponse(
            proposalId = projection.proposalId,
            revisions = projection.revisions.map(ProposalRevisionResponse::from),
        )
    }
}
