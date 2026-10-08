package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendaResult
import com.heymoa.note.application.exception.NoteAgendaNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateNoteAgendaService(private val edit: NoteAgendaEditHandler, private val agendas: NoteAgendaRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String, agendaId: String, content: String): NoteAgendaResult {
        edit.lockEditable(userId, noteId)
        val agenda = agendas.findByNoteIdAndId(noteId, agendaId) ?: throw NoteAgendaNotFoundException()
        agenda.edit(content)
        val saved = agendas.save(agenda)
        log.info("사전 안건 수정 완료: userId={}, noteId={}, agendaId={}", userId, noteId, agendaId)
        return NoteAgendaResult.from(saved)
    }
}
