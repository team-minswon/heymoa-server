package com.heymoa.shared.application.exception

import com.heymoa.shared.domain.BaseException

class TermLimitExceededException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
