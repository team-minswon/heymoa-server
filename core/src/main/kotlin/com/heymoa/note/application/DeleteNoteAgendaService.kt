package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteAgendaNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteNoteAgendaService(private val edit: NoteAgendaEditHandler, private val agendas: NoteAgendaRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String, agendaId: String) {
        edit.lockEditable(userId, noteId)
        val agenda = agendas.findByNoteIdAndId(noteId, agendaId) ?: throw NoteAgendaNotFoundException()
        agendas.delete(agenda)
        edit.changed(noteId)
        log.info("사전 안건 삭제 완료: userId={}, noteId={}, agendaId={}", userId, noteId, agendaId)
    }
}
