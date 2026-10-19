package com.heymoa.note.infra.persistence

import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.note.domain.Agenda
import com.querydsl.core.annotations.QueryProjection

data class AgendaHeaderRow @QueryProjection constructor(
    val agendaId: String,
    val title: String,
    val completed: Boolean,
    val summary: String?,
    val sourceRequestId: String?,
    val sourceRef: String?,
    val ordinal: Int?,
) {
    fun toProjection() = AgendaHeaderProjection(
        agendaId,
        title,
        completed,
        summary,
        sourceRequestId?.let { requestId -> sourceRef?.let { Agenda.Origin(requestId, it) } },
        ordinal,
    )
}
