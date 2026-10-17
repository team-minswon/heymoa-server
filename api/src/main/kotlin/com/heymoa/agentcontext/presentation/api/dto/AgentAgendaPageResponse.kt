package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentAgendaPage

data class AgentAgendaPageResponse(val agendas: List<Agenda>, val nextAgendaId: String?, val hasMore: Boolean) {
    data class Agenda(val agendaId: String, val title: String, val completed: Boolean, val summary: String?)

    companion object {
        fun from(result: AgentAgendaPage) = AgentAgendaPageResponse(
            result.agendas.map { Agenda(it.agendaId, it.title, it.completed, it.summary) },
            result.nextAgendaId,
            result.hasMore,
        )
    }
}
