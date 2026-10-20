package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentCandidates
import com.heymoa.proposal.domain.Proposal

data class AgentProposalCandidatesResponse(
    val proposals: List<AgentProposalResponse>,
    val nextCandidateIndex: Int?,
    val examinedThroughCandidateIndex: Int,
    val batchExhausted: Boolean,
) {
    companion object {
        fun from(result: AgentCandidates<Proposal>) = AgentProposalCandidatesResponse(
            result.items.map(AgentProposalResponse::from),
            result.nextCandidateIndex,
            result.examinedThroughCandidateIndex,
            result.batchExhausted,
        )
    }
}
