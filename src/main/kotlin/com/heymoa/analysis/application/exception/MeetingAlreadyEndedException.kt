package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class MeetingAlreadyEndedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
