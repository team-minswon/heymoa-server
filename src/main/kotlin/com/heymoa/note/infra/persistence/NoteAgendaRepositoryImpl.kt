package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteAgendaRepository
import com.heymoa.note.domain.NoteAgenda
import org.springframework.stereotype.Repository

@Repository
class NoteAgendaRepositoryImpl(private val jpa: NoteAgendaJpaRepository) : NoteAgendaRepository {
    override fun save(agenda: NoteAgenda): NoteAgenda = jpa.save(agenda)
    override fun findAllByNoteId(noteId: String): List<NoteAgenda> = jpa.findAllByNoteIdOrderByIdAsc(noteId)
    override fun findByNoteIdAndId(noteId: String, agendaId: String): NoteAgenda? =
        jpa.findByNoteIdAndId(noteId, agendaId)
    override fun delete(agenda: NoteAgenda) = jpa.delete(agenda)
}
