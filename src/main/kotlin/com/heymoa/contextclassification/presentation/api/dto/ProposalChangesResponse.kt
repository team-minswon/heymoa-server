package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ProposalChangeProjection

data class ProposalChangesResponse(val changes: List<ProposalChangeResponse>) {
    companion object {
        fun from(changes: List<ProposalChangeProjection>) =
            ProposalChangesResponse(changes.map(ProposalChangeResponse::from))
    }
}
