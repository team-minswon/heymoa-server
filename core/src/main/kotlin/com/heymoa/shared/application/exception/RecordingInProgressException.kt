package com.heymoa.shared.application.exception

import com.heymoa.shared.domain.BaseException

class RecordingInProgressException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
