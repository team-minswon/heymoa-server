package com.heymoa.proposal.presentation.api.dto

import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.proposal.domain.ProposalKey
import jakarta.validation.constraints.Min

data class RelationEndpointRequest(@field:Tsid val proposalId: String, @field:Min(1) val revision: Long) {
    fun toKey() = ProposalKey(proposalId, revision)
}
