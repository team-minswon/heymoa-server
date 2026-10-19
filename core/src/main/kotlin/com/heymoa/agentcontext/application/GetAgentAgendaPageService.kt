package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentAgendaPage
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentAgendaPageService(
    private val agendas: AgendaQueryDao,
    private val properties: AgentQueryProperties,
    private val proposals: ProposalQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        noteId: String,
        afterId: String?,
        limit: Int?,
        proposalId: String? = null,
        agendaId: String? = null,
    ): AgentAgendaPage {
        val size = limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit) throw AgentQueryInvalidException()
        if (proposalId != null) {
            val head = proposals.page(
                noteId,
                true,
                null,
                null,
                null,
                1,
                proposalIds = listOf(proposalId),
            ).singleOrNull()
            if (head == null ||
                head.closeReason == ProposalCloseReason.RETRACTED
            ) {
                return AgentAgendaPage(emptyList(), null, false)
            }
        }
        val rows = agendas.headers(
            noteId,
            afterId,
            size + 1,
            agendaIds = agendaId?.let(::listOf),
            proposalId = proposalId,
        )
        if (agendaId != null && rows.isEmpty()) throw AgentQueryItemNotFoundException()
        val selected = rows.take(size)
        val more = rows.size > size
        return AgentAgendaPage(selected, selected.lastOrNull()?.agendaId?.takeIf { more }, more)
    }
}
