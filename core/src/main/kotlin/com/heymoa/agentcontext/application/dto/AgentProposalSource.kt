package com.heymoa.agentcontext.application.dto

import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.proposal.domain.Proposal

data class AgentProposalSource(
    val proposal: Proposal,
    val citations: List<ProposalCitationRowProjection>,
    val speakers: Map<String, AgentSpeaker>,
    val hasMoreEvidence: Boolean,
    val nextCitationId: String?,
    val agendas: List<AgendaHeaderProjection>,
    val hasMoreAgendas: Boolean,
    val nextAgendaId: String?,
)
