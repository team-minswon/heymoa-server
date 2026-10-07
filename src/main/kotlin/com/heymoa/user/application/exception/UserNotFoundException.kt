package com.heymoa.user.application.exception

import com.heymoa.shared.domain.BaseException

class UserNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
