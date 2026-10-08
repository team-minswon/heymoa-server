package com.heymoa.transcription.application.exception

import com.heymoa.shared.domain.BaseException

class ActiveTranscriptionSessionException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
