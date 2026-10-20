package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentProposalSource
import com.heymoa.shared.domain.CitationRole

data class AgentProposalSourceResponse(
    val proposal: AgentProposalResponse,
    val citations: List<Citation>,
    val hasMoreEvidence: Boolean,
    val nextCitationId: String?,
    val agendas: List<AgentAgendaPageResponse.Agenda>,
    val hasMoreAgendas: Boolean,
    val nextAgendaId: String?,
) {
    data class Citation(
        val citationId: String,
        val segmentId: String,
        val role: CitationRole,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val speaker: AgentSpeakerResponse?,
    )
    companion object {
        fun from(result: AgentProposalSource) = AgentProposalSourceResponse(
            AgentProposalResponse.from(result.proposal),
            result.citations.map {
                Citation(
                    requireNotNull(it.citationId),
                    it.segmentId,
                    it.role,
                    it.sequence,
                    it.text,
                    it.startedAtMs,
                    it.endedAtMs,
                    result.speakers[it.segmentId]?.let(AgentSpeakerResponse::from),
                )
            },
            result.hasMoreEvidence,
            result.nextCitationId,
            result.agendas.map { AgentAgendaPageResponse.Agenda(it.agendaId, it.title, it.completed, it.summary) },
            result.hasMoreAgendas,
            result.nextAgendaId,
        )
    }
}
