package com.heymoa.agentcontext.application.dto

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

data class AgentProposalQuery(
    val currentOnly: Boolean = true,
    val kind: ProposalKind? = null,
    val status: ProposalStatus? = null,
    val after: ProposalKey? = null,
    val agendaId: String? = null,
    val limit: Int? = null,
)

data class AgentProposalPage(val proposals: List<Proposal>, val next: ProposalKey?, val hasMore: Boolean)
