package com.heymoa.note.application.exception

import com.heymoa.common.domain.BaseException

class NoteAnalyzedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
