package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentProposalPage
import com.heymoa.agentcontext.application.dto.AgentProposalQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentProposalPageService(
    private val proposals: ProposalQueryDao,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, query: AgentProposalQuery): AgentProposalPage {
        val size = query.limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit ||
            (query.after != null && query.after.revision < 1)
        ) {
            throw AgentQueryInvalidException()
        }
        val rows = proposals.page(
            noteId,
            query.currentOnly,
            query.kind,
            query.status,
            query.after,
            size + 1,
            query.agendaId,
        )
        val selected = rows.take(size)
        val more = rows.size > size
        return AgentProposalPage(selected, selected.lastOrNull()?.key?.takeIf { more }, more)
    }
}
