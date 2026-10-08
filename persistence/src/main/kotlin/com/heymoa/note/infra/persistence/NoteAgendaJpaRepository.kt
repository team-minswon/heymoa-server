package com.heymoa.note.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface NoteAgendaJpaRepository : JpaRepository<NoteAgendaEntity, String> {
    fun findAllByNoteIdOrderByIdAsc(noteId: String): List<NoteAgendaEntity>

    fun findByNoteIdAndId(noteId: String, id: String): NoteAgendaEntity?
}
