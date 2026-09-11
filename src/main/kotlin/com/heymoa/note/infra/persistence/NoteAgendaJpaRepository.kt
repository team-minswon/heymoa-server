package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.NoteAgenda
import org.springframework.data.jpa.repository.JpaRepository

interface NoteAgendaJpaRepository : JpaRepository<NoteAgenda, String> {
    fun findAllByNoteIdOrderByIdAsc(noteId: String): List<NoteAgenda>

    fun findByNoteIdAndId(noteId: String, id: String): NoteAgenda?
}
