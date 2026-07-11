package com.heymoa.user.application.exception

import com.heymoa.common.domain.BaseException

class UserNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
