package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentCandidates
import com.heymoa.agentcontext.application.dto.AgentProposalQuery
import com.heymoa.agentcontext.application.dto.toCandidatePage
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentProposalCandidatesService(
    private val proposals: ProposalQueryDao,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        noteId: String,
        keys: List<ProposalKey>,
        afterIndex: Int,
        query: AgentProposalQuery,
    ): AgentCandidates<Proposal> {
        val size = query.limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit || keys.size > properties.maxCandidates ||
            keys.distinct().size != keys.size ||
            afterIndex !in 0..keys.size || query.after != null
        ) {
            throw AgentQueryInvalidException()
        }
        val rows = proposals.ranked(
            noteId,
            keys.drop(afterIndex),
            query.currentOnly,
            query.kind,
            query.status,
            query.agendaId,
            size + 1,
        )
        return rows.toCandidatePage(keys, size) { it.key }
    }
}
