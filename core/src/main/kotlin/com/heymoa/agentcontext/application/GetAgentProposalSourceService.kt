package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentProposalSource
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentProposalSourceService(
    private val proposals: ProposalQueryDao,
    private val agendas: AgendaQueryDao,
    private val transcripts: InternalTranscriptSyncQueryDao,
    private val speakers: AgentSpeakerHandler,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        noteId: String,
        proposalId: String,
        revision: Long?,
        afterCitationId: String?,
        evidenceLimit: Int?,
        afterAgendaId: String?,
        agendaLimit: Int?,
    ): AgentProposalSource {
        val size = evidenceLimit ?: properties.evidencePageSize
        val agendaSize = agendaLimit ?: properties.defaultLimit
        if (size !in 1..properties.evidencePageSize || agendaSize !in 1..properties.maxLimit ||
            (revision != null && revision < 1) || (afterCitationId != null && revision == null)
        ) {
            throw AgentQueryInvalidException()
        }
        val head = proposals.page(noteId, true, null, null, null, 1, proposalIds = listOf(proposalId)).singleOrNull()
            ?: throw AgentQueryItemNotFoundException()
        val proposal = if (revision ==
            null
        ) {
            head
        } else {
            proposals.revisionsByKeys(noteId, listOf(ProposalKey(proposalId, revision)))
                .singleOrNull() ?: throw AgentQueryItemNotFoundException()
        }
        val citations = proposals.citationPage(noteId, proposal.key, afterCitationId, size + 1)
        val evidence = citations.take(size)
        val sourceAgendas = if (head.closeReason == ProposalCloseReason.RETRACTED) {
            emptyList()
        } else {
            agendas.headers(noteId, afterAgendaId, agendaSize + 1, proposalId = proposalId)
        }
        val segments = transcripts.findSegmentsByIds(noteId, evidence.map { it.segmentId }.toSet())
        val hasMoreEvidence = citations.size > size
        val hasMoreAgendas = sourceAgendas.size > agendaSize
        val selectedAgendas = sourceAgendas.take(agendaSize)
        return AgentProposalSource(
            proposal,
            evidence,
            speakers.read(noteId, segments),
            hasMoreEvidence,
            evidence.lastOrNull()?.citationId?.takeIf { hasMoreEvidence },
            selectedAgendas,
            hasMoreAgendas,
            selectedAgendas.lastOrNull()?.agendaId?.takeIf { hasMoreAgendas },
        )
    }
}
