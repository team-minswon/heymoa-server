package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ProposalRevisionHistoryProjection

data class ProposalRevisionHistoryResponse(val proposalId: String, val revisions: List<ProposalRevisionResponse>) {
    companion object {
        fun from(projection: ProposalRevisionHistoryProjection) = ProposalRevisionHistoryResponse(
            proposalId = projection.proposalId,
            revisions = projection.revisions.map(ProposalRevisionResponse::from),
        )
    }
}
