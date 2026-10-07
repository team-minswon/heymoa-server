package com.heymoa.note.application.exception

import com.heymoa.shared.domain.BaseException

/** 회의가 끝난 노트의 사전 안건은 바꿀 수 없습니다. */
class NoteAgendaFrozenException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
