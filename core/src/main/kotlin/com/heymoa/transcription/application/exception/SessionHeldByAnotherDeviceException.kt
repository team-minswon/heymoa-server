package com.heymoa.transcription.application.exception

import com.heymoa.shared.domain.BaseException

class SessionHeldByAnotherDeviceException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
