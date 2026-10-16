package com.heymoa.note.application.exception

import com.heymoa.shared.domain.BaseException

/** 회의 뒤 분석이 안건을 쓴 노트는 회의 중 확정으로 바꿀 수 없습니다. 그 뒤로는 분석 callback 만 씁니다. */
class NoteAgendasClosedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
