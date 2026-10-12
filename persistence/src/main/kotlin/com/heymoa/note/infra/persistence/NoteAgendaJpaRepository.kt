package com.heymoa.note.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface NoteAgendaJpaRepository : JpaRepository<NoteAgendaEntity, String> {
    /** 사전 안건 CRUD 가 읽는다. 사람이 적은 행(작성자가 있는 행)만이다. */
    fun findAllByNoteIdAndCreatedByIsNotNullOrderByIdAsc(noteId: String): List<NoteAgendaEntity>

    fun findByNoteIdAndIdAndCreatedByIsNotNull(noteId: String, id: String): NoteAgendaEntity?

    /** 정본 순서. ordinal 이 없는 행(옛 CRUD 가 넣은 것)은 끝에 만든 순서로 붙는다. */
    fun findAllByNoteIdOrderByOrdinalAscIdAsc(noteId: String): List<NoteAgendaEntity>

    /** [findAllByNoteIdOrderByOrdinalAscIdAsc] 를 노트 여럿에 한 번에. 노트별 순서는 같다. */
    fun findAllByNoteIdInOrderByOrdinalAscIdAsc(noteIds: Collection<String>): List<NoteAgendaEntity>
}
