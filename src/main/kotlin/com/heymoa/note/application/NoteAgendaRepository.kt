package com.heymoa.note.application

import com.heymoa.note.domain.NoteAgenda

interface NoteAgendaRepository {
    fun save(agenda: NoteAgenda): NoteAgenda

    /** 만든 순서(id 오름차순). */
    fun findAllByNoteId(noteId: String): List<NoteAgenda>

    fun findByNoteIdAndId(noteId: String, agendaId: String): NoteAgenda?

    fun delete(agenda: NoteAgenda)
}
