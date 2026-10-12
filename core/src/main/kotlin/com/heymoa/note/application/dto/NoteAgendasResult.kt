package com.heymoa.note.application.dto

import com.heymoa.note.domain.Agenda

/** 노트의 안건 목록과 그 확정이 반영한 마지막 발화 sequence 입니다. 철회된 명제는 소속에서 빠져 있습니다. */
data class NoteAgendasResult(val asOfSequence: Long?, val agendas: List<Agenda>)
