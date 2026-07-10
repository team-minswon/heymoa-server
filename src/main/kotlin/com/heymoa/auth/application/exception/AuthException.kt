package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

sealed class AuthException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
