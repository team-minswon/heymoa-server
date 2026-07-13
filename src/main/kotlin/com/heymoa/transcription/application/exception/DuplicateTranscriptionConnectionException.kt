package com.heymoa.transcription.application.exception

import com.heymoa.common.domain.BaseException

class DuplicateTranscriptionConnectionException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
