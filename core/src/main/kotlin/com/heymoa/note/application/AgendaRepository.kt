package com.heymoa.note.application

import com.heymoa.note.domain.Agenda

/** 노트 안건 목록. 쓰는 쪽은 노트 잠금(`NoteRepository.findByIdForUpdate`)을 쥔 채 부릅니다. */
interface AgendaRepository {
    /** 정본 순서(처음 생긴 순서)입니다. */
    fun findAllByNoteId(noteId: String): List<Agenda>

    /** 마지막 확정이 반영한 발화 sequence. 아직 확정이 없으면 null 입니다. */
    fun findAsOfSequence(noteId: String): Long?

    /** 노트의 안건을 [agendas] 로 통째로 바꿉니다. 없는 것은 지우고 새 것은 넣습니다. 돌려주는 것은 id 가 채워진 목록입니다. */
    fun replaceAll(noteId: String, agendas: List<Agenda>, asOfSequence: Long?): List<Agenda>
}
