package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

class InvalidRefreshTokenException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
