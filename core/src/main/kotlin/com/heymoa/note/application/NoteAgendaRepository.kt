package com.heymoa.note.application

import com.heymoa.note.domain.NoteAgenda

interface NoteAgendaRepository {
    /** id 가 없으면 새 행, 있으면 바뀐 내용을 반영한다. 돌려주는 것은 id 와 감사 시각이 채워진 새 인스턴스다. */
    fun save(agenda: NoteAgenda): NoteAgenda

    /** 만든 순서(id 오름차순). */
    fun findAllByNoteId(noteId: String): List<NoteAgenda>

    fun findByNoteIdAndId(noteId: String, agendaId: String): NoteAgenda?

    fun delete(agenda: NoteAgenda)
}
