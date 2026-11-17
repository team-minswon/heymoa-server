package com.heymoa.note.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface NoteAgendaJpaRepository : JpaRepository<NoteAgendaEntity, String> {
    fun findAllByNoteIdOrderByOrdinalAscIdAsc(noteId: String): List<NoteAgendaEntity>

    fun findAllByNoteIdInOrderByOrdinalAscIdAsc(noteIds: Collection<String>): List<NoteAgendaEntity>
}
