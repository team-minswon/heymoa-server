package com.heymoa.note.application.exception

import com.heymoa.shared.domain.BaseException

/** 안건 확정이 규칙을 어겼습니다. [rules] 는 깨진 규칙 이름이고 로그에만 남습니다. */
class InvalidNoteAgendasException(val rules: List<Enum<*>>) : BaseException("rules=$rules")
