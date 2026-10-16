package com.heymoa.note.domain

/** 회의록 PDF 에 함께 넣은 붙임입니다. 발송 기록용이고 서버는 PDF 내용을 해석하지 않습니다. */
enum class NoteShareMailInclude {
    AGENDA_LOG,
    TRANSCRIPT,
}
