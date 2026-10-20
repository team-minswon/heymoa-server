package com.heymoa.agentcontext.application.dto

import com.heymoa.note.application.dto.AgendaHeaderProjection

data class AgentAgendaPage(val agendas: List<AgendaHeaderProjection>, val nextAgendaId: String?, val hasMore: Boolean)
