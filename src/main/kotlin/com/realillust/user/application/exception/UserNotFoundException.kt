package com.realillust.user.application.exception

import com.realillust.common.domain.BaseException

class UserNotFoundException(
    message: String? = null,
    cause: Throwable? = null,
) : BaseException(message, cause)
