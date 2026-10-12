package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendaResult
import com.heymoa.note.domain.NoteAgenda
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateNoteAgendaService(private val edit: NoteAgendaEditHandler, private val agendas: NoteAgendaRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String, content: String): NoteAgendaResult {
        edit.lockEditable(userId, noteId)
        val agenda = agendas.save(NoteAgenda.create(noteId, userId, content))
        edit.changed(noteId)
        log.info("사전 안건 생성 완료: userId={}, noteId={}, agendaId={}", userId, noteId, agenda.id)
        return NoteAgendaResult.from(agenda)
    }
}
