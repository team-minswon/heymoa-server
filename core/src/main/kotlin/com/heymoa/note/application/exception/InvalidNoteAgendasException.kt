package com.heymoa.note.application.exception

import com.heymoa.shared.domain.BaseException

class InvalidNoteAgendasException(val rules: List<Enum<*>>) : BaseException("rules=$rules")
