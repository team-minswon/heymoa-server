package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.domain.ProposalKey

data class RelationEndpointResponse(val proposalId: String, val revision: Long) {
    companion object {
        fun from(key: ProposalKey) = RelationEndpointResponse(key.proposalId, key.revision)
    }
}
