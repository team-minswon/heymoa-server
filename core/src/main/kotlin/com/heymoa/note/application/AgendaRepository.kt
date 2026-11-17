package com.heymoa.note.application

import com.heymoa.note.domain.Agenda

/** 쓰는 쪽은 노트 잠금(`NoteRepository.findByIdForUpdate`)을 쥔 채 부릅니다. */
interface AgendaRepository {
    /** 처음 생긴 순서입니다. */
    fun findAllByNoteId(noteId: String): List<Agenda>

    /** 마지막 확정이 반영한 발화 sequence 입니다. 확정이 없으면 null 입니다. */
    fun findAsOfSequence(noteId: String): Long?

    /** 안건을 0개로 확정했어도 참입니다. */
    fun isAnalyzed(noteId: String): Boolean

    /** [analysisRequestId] 는 회의 뒤 분석이 쓸 때의 요청이고 회의 중 확정은 null 입니다. null 은 남은 표지를 지우지 않습니다. */
    fun replaceAll(
        noteId: String,
        agendas: List<Agenda>,
        asOfSequence: Long?,
        analysisRequestId: String? = null,
    ): List<Agenda>
}
