package com.heymoa.transcription.application.exception

import com.heymoa.shared.domain.BaseException

class NotSessionOwnerException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
