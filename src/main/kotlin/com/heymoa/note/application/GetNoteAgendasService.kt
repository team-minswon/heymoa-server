package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendaResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteAgendasService(private val access: NoteAccessHandler, private val agendas: NoteAgendaRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): List<NoteAgendaResult> {
        access.requireNoteMember(userId, noteId)
        return agendas.findAllByNoteId(noteId).map(NoteAgendaResult::from)
    }
}
