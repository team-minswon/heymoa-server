package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteAgendaResult
import java.time.Instant

data class NoteAgendaResponse(
    val agendaId: String,
    val content: String,
    val createdBy: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: NoteAgendaResult) =
            NoteAgendaResponse(result.agendaId, result.content, result.createdBy, result.createdAt)
    }
}
