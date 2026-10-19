package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentProposalQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

data class AgentProposalFilterRequest(
    val currentOnly: Boolean = true,
    val kind: ProposalKind? = null,
    val status: ProposalStatus? = null,
    val afterProposalId: String? = null,
    val afterRevision: Long? = null,
    val agendaId: String? = null,
    val limit: Int? = null,
) {
    fun toQuery(): AgentProposalQuery {
        val after = when {
            afterProposalId == null && afterRevision == null -> null

            afterProposalId != null && afterRevision != null && afterRevision >= 1 -> ProposalKey(
                afterProposalId,
                afterRevision,
            )

            else -> throw AgentQueryInvalidException()
        }
        return AgentProposalQuery(currentOnly, kind, status, after, agendaId, limit)
    }
}
