package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentProposalPage
import com.heymoa.proposal.domain.Proposal
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

data class AgentProposalResponse(
    val proposalId: String,
    val revision: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val createdSequence: Long,
) {
    companion object {
        fun from(proposal: Proposal) = AgentProposalResponse(
            proposal.key.proposalId,
            proposal.key.revision,
            proposal.kind,
            proposal.status,
            proposal.closeReason,
            proposal.content,
            proposal.originSequence,
        )
    }
}

data class AgentProposalPageResponse(
    val proposals: List<AgentProposalResponse>,
    val nextProposalId: String?,
    val nextRevision: Long?,
    val hasMore: Boolean,
) {
    companion object {
        fun from(result: AgentProposalPage) = AgentProposalPageResponse(
            result.proposals.map(AgentProposalResponse::from),
            result.next?.proposalId,
            result.next?.revision,
            result.hasMore,
        )
    }
}
