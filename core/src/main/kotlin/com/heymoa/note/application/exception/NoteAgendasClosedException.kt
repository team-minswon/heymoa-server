package com.heymoa.note.application.exception

import com.heymoa.shared.domain.BaseException

/** 회의가 끝난 노트의 안건은 회의 중 확정으로 바꿀 수 없습니다. 회의 뒤에는 분석 callback 만 씁니다. */
class NoteAgendasClosedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
