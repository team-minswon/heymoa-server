package com.heymoa.diarization.application.exception

import com.heymoa.shared.domain.BaseException

class SpeakerLabelNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
