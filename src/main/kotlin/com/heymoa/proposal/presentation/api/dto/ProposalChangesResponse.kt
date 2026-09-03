package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.ProposalChangeProjection

data class ProposalChangesResponse(val changes: List<ProposalChangeResponse>) {
    companion object {
        fun from(changes: List<ProposalChangeProjection>) =
            ProposalChangesResponse(changes.map(ProposalChangeResponse::from))
    }
}
