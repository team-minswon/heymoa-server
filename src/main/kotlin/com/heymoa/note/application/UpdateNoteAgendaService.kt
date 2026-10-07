package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendaResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateNoteAgendaService(private val agendas: PatchNoteAgendaHandler) {
    @Transactional
    operator fun invoke(userId: String, noteId: String, agendaId: String, content: String): NoteAgendaResult =
        agendas.revise(userId, agendas.lock(userId, noteId, agendaId), content)
}
