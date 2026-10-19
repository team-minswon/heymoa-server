package com.heymoa.note.application.dto

import com.heymoa.note.domain.Agenda

data class AgendaHeaderProjection(
    val agendaId: String,
    val title: String,
    val completed: Boolean,
    val summary: String?,
    val origin: Agenda.Origin? = null,
    val ordinal: Int? = null,
)
