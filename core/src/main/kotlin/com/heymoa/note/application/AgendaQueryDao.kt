package com.heymoa.note.application

import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.note.domain.Agenda

interface AgendaQueryDao {
    fun references(noteId: String, agendaIds: Set<String>, origins: Set<Agenda.Origin>): List<AgendaHeaderProjection>

    fun headers(
        noteId: String,
        afterId: String?,
        limit: Int,
        agendaIds: Collection<String>? = null,
        proposalId: String? = null,
    ): List<AgendaHeaderProjection>
}
